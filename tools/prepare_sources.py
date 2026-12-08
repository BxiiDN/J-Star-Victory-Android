#!/usr/bin/env python3
"""Prepare the patched sources the Android build compiles, from the pinned submodules.

    python3 tools/prepare_sources.py [--force]

  build/toolkit   ps3recomp v0.19.0 (MIT) + jsp-vs-ex's 158 toolkit patches (its own
                  installer/tools/export_toolkit.py) + android/patches/toolkit/*.patch
  build/port/jsp  jsp-vs-ex installer/port/jsp (MIT) + android/patches/jsp/*.patch

Each tree is a git repository whose first commit is the unpatched export ("pristine"),
so `git diff HEAD` there is exactly the Android work; tools/export_patches.py writes it
back to android/patches. Nothing in these trees comes from the game.
"""
import argparse
import pathlib
import shutil
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
JSP = ROOT / "third_party/jsp-vs-ex"


def run(*cmd, cwd=None):
    print("+", " ".join(str(c) for c in cmd), flush=True)
    subprocess.run([str(c) for c in cmd], cwd=cwd, check=True)


def git_pristine(path):
    run("git", "init", "-q", path)
    run("git", "-C", path, "add", "-A")
    run("git", "-C", path, "-c", "user.name=prepare_sources", "-c", "user.email=build@localhost",
        "commit", "-q", "-m", "pristine")


def apply(repo, patches):
    for p in sorted(patches):
        run("git", "-C", repo, "apply", "--whitespace=nowarn", p)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--force", action="store_true", help="re-create the trees (local edits there are lost)")
    ap.add_argument("--dest", default=str(ROOT / "build"), help="where toolkit/ and port/ go (default build/)")
    a = ap.parse_args()
    if not (JSP / "installer/tools/export_toolkit.py").exists():
        sys.exit("third_party/jsp-vs-ex is missing: git submodule update --init --recursive")

    tk = pathlib.Path(a.dest).resolve() / "toolkit"
    port = pathlib.Path(a.dest).resolve() / "port"
    for d in (tk, port):
        if d.exists():
            if not a.force:
                sys.exit(f"{d} exists (use --force to re-create it)")
            shutil.rmtree(d)

    run(sys.executable, JSP / "installer/tools/export_toolkit.py", "--out", tk,
        "--repo", JSP / "third_party/ps3recomp", "--no-fetch")
    git_pristine(tk)
    apply(tk, (ROOT / "android/patches/toolkit").glob("*.patch"))

    port.mkdir(parents=True)
    shutil.copytree(JSP / "installer/port/jsp", port / "jsp")
    git_pristine(port)
    apply(port, (ROOT / "android/patches/jsp").glob("*.patch"))
    print("sources ready:", tk, port / "jsp")


if __name__ == "__main__":
    main()
