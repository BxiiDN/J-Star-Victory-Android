#!/usr/bin/env python3
"""Android link check of the game module, with no game data.

Builds the jsp game module (patched toolkit + patched jsp-vs-ex glue + Android glue)
for arm64-v8a against a STAND-IN lift: a ppu_recomp.h declaring every guest function
the glue names, and a C file defining each of them as an abort(). The result proves
that the runtime, the glue and the Android layer compile and link together with
-Wl,--no-undefined (no missing host symbol, no Windows-only import, no SDL), and that
the module exports exactly jsx_module_main and jsx_module_info.

It is NOT a playable module and is never packaged: every guest function aborts. A real
module comes from tools/module/build_game_module.py with the player's own EBOOT.

    python3 tools/ci/android_link_check.py [--ndk DIR] [--work DIR] [--region US|EU]
"""
import argparse
import importlib.util
import json
import os
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--ndk", default=os.environ.get("ANDROID_NDK_HOME", "/opt/android-sdk/ndk/29.0.14206865"))
    ap.add_argument("--work", default=str(ROOT / "build/linkcheck"))
    ap.add_argument("--toolkit", default=str(ROOT / "build/toolkit"))
    ap.add_argument("--port", default=str(ROOT / "build/port/jsp"))
    ap.add_argument("--glslang", default=str(ROOT / "build/glslang-android"))
    ap.add_argument("--region", choices=("US", "EU"), default="US")
    ap.add_argument("--jobs", default=str(os.cpu_count() or 4))
    a = ap.parse_args()

    work = pathlib.Path(a.work); work.mkdir(parents=True, exist_ok=True)
    tk, port = pathlib.Path(a.toolkit), pathlib.Path(a.port)
    spec = importlib.util.spec_from_file_location("ppu_lifter", tk / "tools/ppu_lifter.py")
    lifter = importlib.util.module_from_spec(spec); spec.loader.exec_module(lifter)

    funcs = sorted({m for p in port.glob("*") if p.suffix in (".cpp", ".h", ".inc")
                    for m in re.findall(r"\bfunc_[0-9A-F]{8}\b", p.read_text(encoding="utf-8", errors="replace"))})
    if a.region == "EU":
        eu = ROOT / "third_party/jsp-vs-ex/tools/ci/eu_lift_funcs.txt"
        have = {ln.strip() for ln in eu.read_text().splitlines() if ln.strip() and not ln.startswith("#")}
        funcs = [f for f in funcs if f in have]
    lift = work / "standin_lift"; lift.mkdir(exist_ok=True)
    (lift / "ppu_recomp.h").write_text(
        lifter.HEADER_PREAMBLE + '\n#ifdef __cplusplus\nextern "C" {\n#endif\nvoid ppu_recomp_register(void);\n'
        + "".join(f"void {f}(ppu_context* ctx);\n" for f in funcs) + '#ifdef __cplusplus\n}\n#endif\n')
    (lift / "standin_lift.c").write_text(
        "/* STAND-IN for the link check only: every guest function aborts. */\n#include <stdlib.h>\n#include \"ppu_recomp.h\"\n"
        + "".join(f"void {f}(ppu_context* ctx) {{ (void)ctx; abort(); }}\n" for f in funcs)
        + "const func_entry function_table[] = {\n"
        + "".join(f'    {{ 0x{f[5:]}ULL, {f}, "{f}" }},\n' for f in funcs)
        + "    { 0, 0, 0 }\n};\n"
        + f"const uint64_t function_table_count = {len(funcs)};\n")
    info = work / "module_info.json"
    info.write_text(json.dumps({"kind": "linkcheck", "playable": False, "title_id": "LINKCHECK",
                                "region": a.region, "host_api": 1}) + "\n")

    bld = work / f"build_{a.region}"
    cfg = ["cmake", "-S", str(port), "-B", str(bld), "-G", "Ninja",
           f"-DCMAKE_TOOLCHAIN_FILE={a.ndk}/build/cmake/android.toolchain.cmake",
           "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-29", "-DANDROID_STL=c++_static",
           "-DCMAKE_BUILD_TYPE=Release",
           f"-DPS3RECOMP_DIR={tk}", f"-DRECOMP_DIR={lift}", "-DPORT_ENABLE_SPU=OFF",
           "-DPS3RECOMP_RSX_VULKAN=ON", f"-DJSX_NATIVE_DIR={ROOT / 'native'}",
           "-DJSX_TITLE_ID=LINKCHECK", f"-DJSX_MODULE_INFO_FILE={info}", f"-DJSP_GAME_REGION={a.region}",
           f"-Dglslang_DIR={a.glslang}/lib/cmake/glslang", f"-DCMAKE_FIND_ROOT_PATH={a.glslang}",
           f"-DPython3_EXECUTABLE={sys.executable}"]
    r = subprocess.run(cfg)
    if r.returncode: return r.returncode
    r = subprocess.run(["ninja", "-C", str(bld), "-j", a.jobs, "jsp"])
    if r.returncode: return r.returncode
    so = next(bld.glob("libjsx_game_LINKCHECK.so"), None)
    if not so:
        print("no module produced"); return 1
    nm = pathlib.Path(a.ndk) / "toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm"
    out = subprocess.run([str(nm), "-D", "--defined-only", str(so)], capture_output=True, text=True).stdout
    exports = sorted(l.split()[-1] for l in out.splitlines() if l.split() and l.split()[1] in ("T", "D", "B", "R", "W"))
    print("exports:", exports)
    und = subprocess.run([str(nm), "-D", "--undefined-only", str(so)], capture_output=True, text=True).stdout
    libs = subprocess.run([str(pathlib.Path(a.ndk) / "toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"), "-d", str(so)],
                          capture_output=True, text=True).stdout
    print("needed:", re.findall(r"Shared library: \[(.+?)\]", libs))
    print("undefined (resolved from those):", len(und.splitlines()))
    print("size:", so.stat().st_size)
    ok = exports == ["jsx_module_info", "jsx_module_main"]
    print("LINK CHECK", "PASSED" if ok else "FAILED (unexpected exports)")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
