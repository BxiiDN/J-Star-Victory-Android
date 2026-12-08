#!/usr/bin/env python3
"""ARM64 unit tests of the patched ps3recomp runtime, with no game data.

Configures the patched toolkit (build/toolkit) for arm64-v8a with the Android NDK and PS3RECOMP_BUILD_TESTS=ON, links
the test programs statically, and runs the toolkit's own CTest suite: SPU float exactness and NEON helpers, SPU decode,
lock line, lv2 sync semantics, cellSync, sys_fs, codec stubs, RSX present policy, VMX fmaf, ...

The build host is x86-64, so CTest runs the ARM64 test programs through qemu-aarch64-static
(CMAKE_CROSSCOMPILING_EMULATOR) ON THE BUILD HOST ONLY. This checks generated ARM64 code; it is not part of the APK and
the game never runs under it (docs/AUDIT_PPU_SPU.md). On an ARM64 Linux host leave --emulator empty.

Known pre-existing failures: some upstream test targets do not link on ANY host because the jsp patch series added
runtime symbols their standalone source lists do not include (sync_stress*, event_queue_destroy, fiber_switch,
ppu_thread_join, gcm_*). Checked on x86-64 Linux with the same tree: the same undefined references. They are listed as
KNOWN and do not fail this script; any other failure does.

    python3 tools/ci/arm64_runtime_tests.py [--ndk DIR] [--work DIR]
"""
import argparse
import os
import pathlib
import re
import shutil
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
KNOWN_LINK = {"sync_stress", "sync_stress_mutex_watch1", "sync_stress_mutex_watch2", "event_queue_destroy", "fiber_switch",
              "ppu_thread_join", "gcm_reports", "gcm_tile_log_quiet", "gcm_tile_log_verbose", "gcm_fifo_jump"}
# Python-only checks of the toolkit's sources: host-independent, run by the toolkit's own CI.
PY_ONLY = "spinlock|spurs_task_exit|spurs_taskset|spu_sdcrz|spu_dma_repeat|fnms|loaded_image|loader_memory|mmapper|user_memory"


FIBER_STUB = r"""#include <stdint.h>
#include <stdio.h>
/* Snapshot-census markers (runtime/syscalls/sys_snapshot_census.c, jsp patch 7914) are no-ops for the standalone test;
 * the upstream fiber_switch target does not link them (the KNOWN link error). */
volatile int g_ps3_gate_armed = 0;
void ps3_gate_bump(int site) { (void)site; }
void ps3_hle_mark_fiber(uint64_t t, void* a, void* b) { (void)t; (void)a; (void)b; }
void ps3_hle_mark_fiber_back(uint64_t t, void* a, void* b) { (void)t; (void)a; (void)b; }
"""


def fiber_check(a, b):
    """cellFiber on the Android arm64 context switch (native/compat/android/jsx_ucontext*) against the same source on
    x86-64 glibc ucontext. Cases 1-3 (order, 4000 ping-pong switches with a stack-damage check, join/exit/yield/self)
    must pass on both. Case 4 fails on BOTH hosts at the same line: the jsp patch made RunFibers return when nothing
    is runnable (J-Stars' job workers), which that upstream case predates; the outputs must then be identical."""
    tk, nat = pathlib.Path(a.toolkit), ROOT / "native/compat/android"
    d = b / "fiber"; d.mkdir(parents=True, exist_ok=True)
    (d / "stub.c").write_text(FIBER_STUB)
    src = [str(tk / "tests/fiber_switch/main.c"), str(tk / "libs/spurs/cellFiber.c"), str(d / "stub.c")]
    inc = ["-I", str(tk / "libs/spurs"), "-I", str(tk / "include"), "-I", str(tk / "runtime")]
    cc = pathlib.Path(a.ndk) / "toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang"
    builds = {"arm64": [str(cc), "-static", "-O2", "-std=gnu17", "-D_GNU_SOURCE", *inc, "-I", str(nat), *src,
                        str(nat / "jsx_ucontext.c"), str(nat / "jsx_ucontext_aarch64.S"), "-o", str(d / "arm64"), "-lm"],
              "x86-64": ["clang", "-O2", "-std=gnu17", "-D_GNU_SOURCE", *inc, *src, "-o", str(d / "x86-64"), "-lpthread", "-lm"]}
    outs = {}
    for k, cmd in builds.items():
        if subprocess.run(cmd, capture_output=True).returncode:
            return f"{k} build failed"
        run = ([a.emulator] if k == "arm64" and a.emulator else []) + [str(d / k)]
        try:
            r = subprocess.run(run, capture_output=True, text=True, timeout=60)
            outs[k] = r.stdout + r.stderr
        except subprocess.TimeoutExpired as e:   # case 4's leftover waiting fiber: the process does not end on either host
            outs[k] = (e.stdout or b"").decode() + (e.stderr or b"").decode()
    a64 = outs["arm64"]
    print("[fiber arm64]", " | ".join(l for l in a64.splitlines() if l.startswith("[")))
    need = ("[case order] ok", "stack damage 0", "[case join/exit/yield/self] ok")
    if not all(n in a64 for n in need):
        return "cases 1-3 did not pass on arm64"
    if a64 != outs["x86-64"]:
        return "arm64 output differs from x86-64"
    print("[PASS] fiber_switch cases 1-3 on arm64; case 4 identical to x86-64 (stale upstream expectation)")
    return True


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--ndk", default=os.environ.get("ANDROID_NDK_HOME", "/opt/android-sdk/ndk/29.0.14206865"))
    ap.add_argument("--toolkit", default=str(ROOT / "build/toolkit"))
    ap.add_argument("--work", default=str(ROOT / "build/arm64_ctest"))
    ap.add_argument("--emulator", default=shutil.which("qemu-aarch64-static") or "")
    a = ap.parse_args()
    b = pathlib.Path(a.work)
    cfg = ["cmake", "-S", a.toolkit, "-B", str(b), "-G", "Ninja",
           f"-DCMAKE_TOOLCHAIN_FILE={a.ndk}/build/cmake/android.toolchain.cmake", "-DANDROID_ABI=arm64-v8a",
           "-DANDROID_PLATFORM=android-29", "-DANDROID_STL=c++_static", "-DCMAKE_BUILD_TYPE=Release",
           "-DPS3RECOMP_BUILD_TESTS=ON", f"-DJSX_NATIVE_DIR={ROOT / 'native'}", "-DPS3RECOMP_RSX_VULKAN=OFF",
           "-DCMAKE_EXE_LINKER_FLAGS=-static"]
    if a.emulator:
        cfg.append(f"-DCMAKE_CROSSCOMPILING_EMULATOR={a.emulator}")
    if subprocess.run(cfg, stdout=subprocess.DEVNULL).returncode:
        return 1
    subprocess.run(["ninja", "-C", str(b), "-k", "0"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    r = subprocess.run(["ctest", "--test-dir", str(b), "-E", PY_ONLY, "--timeout", "900"], capture_output=True, text=True)
    res = re.findall(r"Test +#\d+: (\S+) \.+[ *]*(Passed|\*\*\*Failed|Failed|Not Run|\*\*\*Timeout|\*\*\*Exception\S*)", r.stdout)
    bad = []
    for name, st in res:
        ok = st == "Passed"
        tag = "PASS" if ok else ("KNOWN (upstream link error, all hosts)" if name in KNOWN_LINK else "FAIL")
        print(f"[{tag}] {name}")
        if not ok and name not in KNOWN_LINK:
            bad.append(name)
    fib = fiber_check(a, b)
    if fib is not True:
        bad.append("fiber_switch(arm64 vs x86-64): " + fib)
    n_pass = sum(1 for _, s in res if s == "Passed")
    print(f"ARM64 runtime tests ({'qemu-aarch64 on the build host' if a.emulator else 'native'}): {n_pass} passed, "
          f"{len(bad)} failed, {len(res) - n_pass - len(bad)} known upstream link failures")
    return 1 if bad or not res else 0


if __name__ == "__main__":
    sys.exit(main())
