#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Apply the experimental search patch to a temporary copy of one production source."""

import argparse
from pathlib import Path
import subprocess


HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
SOURCE = Path("src/main/java/cernunos/slimdeo/application/conversion/Av1SettingSearch.java")


def prepare(output):
    output = output.resolve()
    output.mkdir()
    source = output / SOURCE
    source.parent.mkdir(parents=True)
    source.write_text((ROOT / SOURCE).read_text(encoding="utf-8"), encoding="utf-8", newline="\n")
    patch = (HERE / "Av1SettingSearch.patch").read_text(encoding="utf-8").encode("utf-8")
    subprocess.run(
        ["git", "apply", "--no-index", "--include=" + SOURCE.as_posix(), "-"],
        cwd=output, input=patch, check=True,
    )
    return source


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path, help="New directory for the experimental Java source")
    args = parser.parse_args()
    print(prepare(args.output))


if __name__ == "__main__":
    main()
