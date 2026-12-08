#!/usr/bin/env python3
"""Build the J-Stars game module for Android ARM64 from the player's OWN decrypted EBOOT.

Static recompilation, done once before the game is run, on a PC (Linux, or WSL on Windows): the PS3 PowerPC and SPU
code of the player's EBOOT.elf is translated to C/C++ by the ps3recomp v0.19.0 tools exactly as jsp-vs-ex's
installer does it (installer/tools/firstrun.py: ppu_loader -> find_functions -> ppu_lifter with --code-end, --toc,
--hle-stubs, the instruction patches and the LOD/game hooks; lift_jobs.py for the 18 JOBCRT SPU jobs), then compiled
by the Android NDK clang into libjsx_game_<TITLE_ID>.so for arm64-v8a. Nothing is interpreted or JIT-compiled at run
time: the module holds native ARM64 code only (docs/AUDIT_PPU_SPU.md).

The result is derived from the player's copy of a commercial game: it is for the player's own device and must not be
shared or published. This repository and the APK contain none of it.

    python3 tools/module/build_game_module.py --eboot /path/EBOOT.elf [--disc /path/PS3_GAME/..] --out OUT_DIR
                                              [--ndk DIR] [-j N] [--allow-unknown-eboot] [--check-only] [--no-eboot]

Output (OUT_DIR):
    jsx-module-<TITLE_ID>.zip   import this in the launcher (Game module > Import)
        module.json             title, region, edition, EBOOT hashes, tool and patch versions, build date
        lib/arm64-v8a/libjsx_game_<TITLE_ID>.so
        eboot/EBOOT.elf         the input EBOOT (the game reads it at run time); left out with --no-eboot
    work/                       lift, SPU jobs, CMake build and logs (can be deleted after a successful build)

Exit codes: 0 built (or --check-only passed), 1 a check failed, 2 a build step failed.
"""
import argparse
import datetime
import hashlib
import importlib.util
import json
import os
import pathlib
import platform
import shutil
import subprocess
import sys
import time
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
JSP = ROOT / "third_party/jsp-vs-ex"
HOST_API_VERSION = 1   # native/include/jsx_host_api.h JSX_HOST_API_VERSION

# Titles of the J-Stars Victory family as PS3 discs. Only VS+ (US/EU 1.00) is ported by jsp-vs-ex, whose hooks sit at
# fixed addresses of that program; anything else is refused instead of being built as something it is not.
# ASSUMPTION: BLJS10250 is the Japanese PS3 disc of the original "J-Stars Victory VS" (no jsp-vs-ex support).
OTHER_EDITIONS = {"BLJS10250": "J-Stars Victory VS (Japan, PS3): the original edition, not VS+; jsp-vs-ex does not support it"}


def load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def say(log, msg):
    print(msg, flush=True)
    if log:
        log.write(msg + "\n")
        log.flush()


def run(log, name, cmd, logfile, cwd=None, env=None):
    t = time.time()
    say(log, f"[{name}] {' '.join(str(c) for c in cmd)[:300]}")
    with open(logfile, "w", encoding="utf-8", errors="replace") as f:
        rc = subprocess.run([str(c) for c in cmd], stdout=f, stderr=subprocess.STDOUT, cwd=cwd, env=env).returncode
    dt = time.time() - t
    say(log, f"[{name}] {'ok' if rc == 0 else f'FAILED rc={rc} (see {logfile})'} in {dt:.0f} s")
    return rc == 0


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def checks(a, fr, log):
    """The installer's preflight for the EBOOT (E1-E3) and, with --disc, the disc folder's title id (D1/D2). Returns
    (ok, region, entry) where entry is the matching eboot_ids.json row (None for an allowed unknown build)."""
    tid = None
    if a.disc:
        sfo = pathlib.Path(a.disc) / "PS3_GAME" / "PARAM.SFO"
        if not sfo.is_file():
            say(log, f"FAIL D1 {sfo} is missing: --disc must be the folder that holds PS3_GAME")
            return False, None, None
        tid = fr.sfo_field(sfo, "TITLE_ID")
        title = fr.sfo_field(sfo, "TITLE")
        ver = fr.sfo_field(sfo, "APP_VER") or fr.sfo_field(sfo, "VERSION")
        if tid in OTHER_EDITIONS:
            say(log, f"FAIL D2 title id {tid} ({title}): {OTHER_EDITIONS[tid]}")
            return False, None, None
        if tid not in fr.TITLE_IDS:
            say(log, f"FAIL D2 title id {tid!r} ({title}) is not a supported disc; supported: " +
                ", ".join(f"{k} ({v})" for k, v in fr.TITLE_IDS.items()))
            return False, None, None
        say(log, f"OK   D2 {tid} {title} {ver} ({fr.TITLE_IDS[tid]} disc)")
    results = fr.check_eboot(a.eboot, None, tid, a.allow_unknown_eboot)
    ok = True
    for lvl, code, text in results:
        say(log, f"{lvl:4} {code} {text}")
        ok &= lvl != "FAIL"
    if not ok:
        return False, None, None
    data = pathlib.Path(a.eboot).read_bytes()
    whole, seg = hashlib.sha256(data).hexdigest(), fr.segment_hash(data)
    entry = next((e for e in fr.known_eboots() if e["sha256"] == whole or (seg and e["segment_sha256"] == seg)), None)
    if entry:
        region = entry["region"]
    elif tid:
        region = fr.TITLE_IDS[tid]
    else:
        say(log, "FAIL E3 an unknown EBOOT needs --disc so its region (code range) is known")
        return False, None, None
    return True, region, entry


def step_lift(a, fr, port, tk, region, work, log):
    an, out = work / "analysis", work / "recompiled"
    shutil.rmtree(out, ignore_errors=True)
    an.mkdir(parents=True, exist_ok=True)
    out.mkdir(parents=True, exist_ok=True)
    py = [sys.executable, "-X", "utf8"]
    # ppu_loader names its outputs after the input's stem and the steps below read EBOOT.*.json (as firstrun.py): the
    # player's file is linked in under that name (a link, not a copy; the file itself is only read).
    inp = work / "input"
    inp.mkdir(exist_ok=True)
    link = inp / "EBOOT.elf"
    link.unlink(missing_ok=True)
    try:
        link.symlink_to(pathlib.Path(a.eboot).resolve())
    except OSError:
        shutil.copy2(a.eboot, link)
    e = str(link)
    if not run(log, "lift: ppu_loader", [*py, tk / "tools/ppu_loader.py", e, "-o", str(an) + os.sep], an / "ppu_loader.log"):
        return False
    funcs = an / "functions.json"
    if not run(log, "lift: find_functions", [*py, tk / "tools/find_functions.py", e, "--seed-json", an / "EBOOT.functions.json",
                                             "--output", funcs], an / "find_functions.log"):
        return False
    lod = load("jsp_lod_hooks", port / "lod_hooks.py")
    lod_args = (port / "lift_lod_hooks.json", e, region, tk / "tools/ppu_lifter.py")
    jobs_args = ["--toc", fr.TOC, "-j"]
    patches = port / fr.INSN_PATCHES
    if region == "US" and patches.is_file():   # US 1.00 addresses only, as firstrun.insn_patches
        jobs_args = ["--insn-patches", str(patches), *jobs_args]
    if lod.plan(*lod_args)["enabled"]:          # as firstrun.merged_fn_hooks: LOD hooks + game hooks
        spec = json.loads((port / "lift_lod_hooks.json").read_text())
        gh = port / "lift_game_hooks.json"
        extra = json.loads(gh.read_text()) if gh.is_file() else {"hooks": []}
        seen = {int(x["addr"], 0) for x in spec["hooks"]}
        hooks = list(spec["hooks"]) + [x for x in extra.get("hooks", []) if int(x["addr"], 0) not in seen]
        fh = an / "fn_hooks_all.json"
        fh.write_text(json.dumps({"schema": 1, "hooks": hooks}, indent=1) + "\n")
        jobs_args = ["--fn-hooks", str(fh), *jobs_args]
    if not run(log, "lift: ppu_lifter", [*py, tk / "tools/ppu_lifter.py", e, "--functions", funcs, "--hle-stubs",
                                         an / "EBOOT.imports.json", "--code-end", fr.CODE_END[region], "--chunks", "64",
                                         *jobs_args, str(a.jobs), "--output", out], work / "lift.log"):
        return False
    try:
        lod.stamp(out, *lod_args)
    except Exception as ex:   # the receipt the CMake configure verifies (JSP_LOD_VERIFY)
        say(log, f"[lift] LOD hook verification failed: {ex}")
        return False
    n = len(list(out.glob("ppu_recomp_*.cpp")))
    say(log, f"[lift] {n} lifted files")
    return n > 0 and (out / "ppu_recomp.h").is_file()


def step_spu(a, tk, work, log):
    spu = work / "spu"
    shutil.rmtree(spu, ignore_errors=True)
    ok = run(log, "spu: jobs", [sys.executable, "-I", JSP / "installer/tools/lift_jobs.py", "--eboot", pathlib.Path(a.eboot).resolve(),
                                "--ps3recomp", tk, "--out", spu, "-j", str(min(4, a.jobs))], work / "spu.log")
    n = len(list(spu.glob("*/spu_recomp.c")))
    say(log, f"[spu] {n} lifted job images")
    return ok and n > 0 and (spu / "spu_workloads.c").is_file()


def step_build(a, port, tk, region, tid, info_file, work, log):
    b = work / "build"
    cfg = ["cmake", "-S", port, "-B", b, "-G", "Ninja",
           f"-DCMAKE_TOOLCHAIN_FILE={a.ndk}/build/cmake/android.toolchain.cmake",
           "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-29", "-DANDROID_STL=c++_static",
           "-DCMAKE_BUILD_TYPE=Release", "-DCMAKE_C_FLAGS_RELEASE=-O2 -DNDEBUG", "-DCMAKE_CXX_FLAGS_RELEASE=-O2 -DNDEBUG",
           f"-DPS3RECOMP_DIR={tk}", f"-DRECOMP_DIR={work / 'recompiled'}", f"-DSPU_DIR={work / 'spu'}", "-DPORT_ENABLE_SPU=ON",
           f"-DJSP_EBOOT={pathlib.Path(a.eboot).resolve()}", f"-DJSP_GAME_REGION={region}",
           "-DPS3RECOMP_RSX_VULKAN=ON", f"-DJSX_NATIVE_DIR={ROOT / 'native'}",
           f"-DJSX_TITLE_ID={tid}", f"-DJSX_MODULE_INFO_FILE={info_file}",
           f"-Dglslang_DIR={a.glslang}/lib/cmake/glslang", f"-DCMAKE_FIND_ROOT_PATH={a.glslang}",
           f"-DPython3_EXECUTABLE={sys.executable}"]
    if not run(log, "build: configure", cfg, work / "configure.log"):
        return None
    jobs = a.build_jobs or a.jobs
    if not run(log, "build: compile", ["ninja", "-C", b, "-j", str(jobs), "jsp"], work / "build.log"):
        return None
    so = b / f"libjsx_game_{tid}.so"
    return so if so.is_file() else None


def module_exports(a, so):
    nm = pathlib.Path(a.ndk) / "toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm"
    out = subprocess.run([str(nm), "-D", "--defined-only", str(so)], capture_output=True, text=True).stdout
    return sorted(l.split()[-1] for l in out.splitlines() if len(l.split()) >= 3 and l.split()[1] in "TDBRW")


def tree_digest(path):
    h = hashlib.sha256()
    for p in sorted(pathlib.Path(path).rglob("*")):
        if p.is_file():
            h.update(str(p.relative_to(path)).encode() + b"\0" + p.read_bytes())
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--eboot", required=True, help="your decrypted EBOOT.elf (made from the disc's PS3_GAME/USRDIR/EBOOT.BIN)")
    ap.add_argument("--disc", help="the disc folder (holds PS3_GAME): checks the title id against the EBOOT")
    ap.add_argument("--out", default=str(ROOT / "build/game_module"))
    ap.add_argument("--ndk", default=os.environ.get("ANDROID_NDK_HOME", "/opt/android-sdk/ndk/29.0.14206865"))
    ap.add_argument("--glslang", default=str(ROOT / "build/glslang-android"))
    ap.add_argument("-j", "--jobs", type=int, default=os.cpu_count() or 4)
    ap.add_argument("--build-jobs", type=int, default=0, help="parallel compiles (default: -j; about 1 GB RAM each)")
    ap.add_argument("--allow-unknown-eboot", action="store_true", help="build an EBOOT that is not a known 1.00 build (unsupported)")
    ap.add_argument("--check-only", action="store_true", help="run the checks and stop")
    ap.add_argument("--no-eboot", action="store_true", help="do not put EBOOT.elf into the package (keep it in PS3_GAME/USRDIR instead)")
    a = ap.parse_args()

    out = pathlib.Path(a.out)
    work = out / "work"
    work.mkdir(parents=True, exist_ok=True)
    log = open(out / "build_game_module.log", "w", encoding="utf-8")
    say(log, f"build_game_module {datetime.datetime.now(datetime.timezone.utc).isoformat(timespec='seconds')}")
    fr = load("jsp_firstrun", JSP / "installer/tools/firstrun.py")

    ok, region, entry = checks(a, fr, log)
    if not ok:
        say(log, "checks FAILED: nothing was built")
        return 1
    tid = entry["title_id"] if entry else next(k for k, v in fr.TITLE_IDS.items() if v == region)
    say(log, f"checks passed: {tid} ({region}){' known build ' + entry['app_ver'] if entry else ' UNSUPPORTED build'}")
    if a.check_only:
        return 0

    tk, port = ROOT / "build/toolkit", ROOT / "build/port/jsp"
    if not (tk / "tools/ppu_lifter.py").is_file() or not (port / "CMakeLists.txt").is_file():
        if not run(log, "prepare sources", [sys.executable, ROOT / "tools/prepare_sources.py"], out / "prepare.log"):
            return 2
    for tool in ("cmake", "ninja"):
        if not shutil.which(tool):
            say(log, f"FAIL {tool} is not on PATH")
            return 2
    if not (pathlib.Path(a.ndk) / "build/cmake/android.toolchain.cmake").is_file():
        say(log, f"FAIL no Android NDK at {a.ndk} (tools/setup_build_env.sh installs one)")
        return 2
    if not (pathlib.Path(a.glslang) / "lib/cmake/glslang").is_dir():
        say(log, f"FAIL no glslang for Android at {a.glslang} (tools/setup_build_env.sh builds it)")
        return 2

    if not step_lift(a, fr, port, tk, region, work, log):
        return 2
    if not step_spu(a, tk, work, log):
        return 2
    data = pathlib.Path(a.eboot).read_bytes()
    info = {
        "schema": 1, "kind": "jsx-game-module", "host_api": HOST_API_VERSION,
        "title_id": tid, "region": region, "edition": "J-Stars Victory VS+",
        "app_ver": entry["app_ver"] if entry else "unknown", "known_build": bool(entry),
        "eboot_sha256": hashlib.sha256(data).hexdigest(), "eboot_segment_sha256": fr.segment_hash(data),
        "eboot_self_sha256": entry.get("self_sha256", "") if entry else "",
        "toolkit": "ps3recomp v0.19.0 + jsp-vs-ex patch series + android/patches/toolkit",
        "toolkit_patch_sha256": sha256(ROOT / "android/patches/toolkit/0001-android-arm64-port.patch"),
        "jsp_patch_sha256": sha256(ROOT / "android/patches/jsp/0001-android-arm64-port.patch"),
        "lift_sha256": tree_digest(work / "recompiled"), "spu_sha256": tree_digest(work / "spu"),
        "abi": "arm64-v8a", "min_sdk": 29, "eboot_in_package": not a.no_eboot,
        "built_utc": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
        "build_host": f"{platform.system()} {platform.machine()}",
        "private": "Derived from the player's own EBOOT. For the player's own device only: do not share or publish.",
    }
    info_file = work / "module_info.json"
    info_file.write_text(json.dumps(info, indent=1) + "\n")
    so = step_build(a, port, tk, region, tid, info_file, work, log)
    if not so:
        return 2
    exports = module_exports(a, so)
    if exports != ["jsx_module_info", "jsx_module_main"]:
        say(log, f"FAIL the module exports {exports}, expected only jsx_module_main and jsx_module_info")
        return 2
    strip = pathlib.Path(a.ndk) / "toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
    final = work / so.name
    if not run(log, "strip", [strip, "--strip-unneeded", "-o", final, so], work / "strip.log"):
        return 2
    info["so_name"] = final.name
    info["so_sha256"] = sha256(final)
    info["so_bytes"] = final.stat().st_size
    pkg = out / f"jsx-module-{tid}.zip"
    with zipfile.ZipFile(pkg, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("module.json", json.dumps(info, indent=1) + "\n")
        z.write(final, f"lib/arm64-v8a/{final.name}")
        # The game reads its own decrypted EBOOT at run time (data segments, argv[1]). It travels with the module so
        # the player does not have to put EBOOT.elf into the game folder; --no-eboot leaves it out (then the launcher
        # uses PS3_GAME/USRDIR/EBOOT.elf from the game folder, checked against eboot_sha256).
        if not a.no_eboot:
            z.write(a.eboot, "eboot/EBOOT.elf")
    say(log, f"[package] {pkg} ({pkg.stat().st_size / 1e6:.1f} MB; module {info['so_bytes'] / 1e6:.1f} MB)")
    say(log, "Import it in the launcher: Game module > Import. Keep it private: it is made from your EBOOT.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
