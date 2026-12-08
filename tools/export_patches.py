#!/usr/bin/env python3
"""Write the Android work in build/toolkit and build/port back to android/patches.

    python3 tools/export_patches.py

Each tree's first commit is the unpatched export (tools/prepare_sources.py), so the
patch is `git diff HEAD` with new files included.
"""
import pathlib
import subprocess

ROOT = pathlib.Path(__file__).resolve().parents[1]


def export(repo, out):
    subprocess.run(["git", "-C", str(repo), "add", "-A"], check=True)
    diff = subprocess.run(["git", "-C", str(repo), "diff", "--cached", "--binary", "HEAD"],
                          check=True, capture_output=True).stdout
    subprocess.run(["git", "-C", str(repo), "reset", "-q"], check=True)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(diff)
    print(f"{out.relative_to(ROOT)}: {diff.count(b'diff --git')} file(s)")


export(ROOT / "build/toolkit", ROOT / "android/patches/toolkit/0001-android-arm64-port.patch")
export(ROOT / "build/port", ROOT / "android/patches/jsp/0001-android-arm64-port.patch")
