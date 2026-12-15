#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""Package the already compiled qualification, not a second application implementation."""

import argparse
import json
from pathlib import Path
import shutil
import subprocess
import sys

import compare_amf as amf
from compare_batches import locate_tool


def bundle(work, destination):
    report = json.loads((work / "summary.json").read_text(encoding="utf-8"))
    engine = report["engine"]
    if report["status"] != "complete" or not engine.get("tracked_worktree_clean"):
        raise ValueError("Build the kit from a successful clean qualification")
    destination.mkdir()
    (destination / "revision.json").write_text(json.dumps({"revision": engine["revision"]}) + "\n", encoding="utf-8")
    for name in ("driver-classes", "amf-classes"):
        shutil.copytree(work / name, destination / name)
    shutil.copytree(amf.ROOT / "target/classes", destination / "classes")
    for directory, files in ((amf.HERE, ("compare_amf.py", "generate_corpus.py", "run-windows.ps1", "launcher-checkpoint.ps1")),
                             (amf.batches.HERE, ("compare_batches.py", "compare_history.py", "source_availability.py"))):
        target = destination / directory.relative_to(amf.ROOT)
        target.mkdir(parents=True)
        for name in files:
            shutil.copy2(directory / name, target / name)
    for name in ("Tester-Slimdeo.cmd", "start-qualification.ps1"):
        shutil.copy2(amf.HERE / name, destination / name)
    shutil.copy2(amf.ROOT / "LICENSE", destination)
    shutil.copy2(amf.ROOT / "docs/qualification-av1-amf-windows.md", destination / "PROTOCOLE.md")
    # Use the same JDK as the compiled classes; retain its notices in the generated image.
    subprocess.run([locate_tool("jlink"), "--add-modules", "java.desktop,java.logging,java.xml,jdk.localedata,jdk.unsupported",
                    "--output", destination / "runtime", "--strip-debug", "--no-header-files", "--no-man-pages"],
                   check=True, timeout=180)
    # The runner has a pinned standard CPython distribution. Copy only its interpreter,
    # standard library and licenses, not its development environments or site packages.
    base = Path(sys.base_prefix)
    python = destination / "python"
    python.mkdir()
    for name in ("python.exe", "python3.dll", "LICENSE.txt"):
        shutil.copy2(base / name, python / name)
    for pattern in ("python3[0-9]*.dll", "vcruntime*.dll"):
        for path in base.glob(pattern):
            shutil.copy2(path, python / path.name)
    shutil.copytree(base / "DLLs", python / "DLLs")
    shutil.copytree(base / "Lib", python / "Lib", ignore=shutil.ignore_patterns("site-packages", "__pycache__", "test", "tests"))
    (destination / "RUNTIMES.txt").write_text(
        f"CPython {sys.version.split()[0]} – standard runtime, source: https://www.python.org/downloads/\n"
        "Java 25 – runtime image generated from the CI Temurin JDK; license notices included under runtime/legal.\n"
        "The qualification downloads the pinned FFmpeg archive separately; it is not redistributed in this kit.\n",
        encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("work", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    if sys.platform != "win32":
        parser.error("The Windows kit must be built on Windows")
    bundle(args.work.resolve(), args.destination.resolve())
