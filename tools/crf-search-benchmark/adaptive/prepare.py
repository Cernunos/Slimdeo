#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Apply the experimental search patch to a temporary copy of one production source."""

import argparse
import os
from pathlib import Path
import subprocess


HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
SOURCE = Path("src/main/java/cernunos/slimdeo/application/conversion/Av1SettingSearch.java")


def prepare(output, patch_path):
    output = output.resolve()
    output.mkdir()
    source = output / SOURCE
    source.parent.mkdir(parents=True)
    original = (ROOT / SOURCE).read_text(encoding="utf-8")
    source.write_text(original, encoding="utf-8", newline="\n")
    patch = patch_path.read_text(encoding="utf-8").encode("utf-8")
    # The patch paths are relative to the generated source tree, even when it sits inside a Git checkout.
    environment = {**os.environ, "GIT_CEILING_DIRECTORIES": str(output.parent)}
    subprocess.run(
        ["git", "apply", "--no-index", "--include=" + SOURCE.as_posix(), "-"],
        cwd=output, env=environment, input=patch, check=True,
    )
    if source.read_text(encoding="utf-8") == original:
        raise ValueError("The patch did not change the CRF search source")
    return source


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path, help="New directory for the experimental Java source")
    parser.add_argument("--patch", type=Path, default=HERE / "Av1SettingSearch.patch", help="Patch for the search variant")
    args = parser.parse_args()
    print(prepare(args.output, args.patch))


if __name__ == "__main__":
    main()
