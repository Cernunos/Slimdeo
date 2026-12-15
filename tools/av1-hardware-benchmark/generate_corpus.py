#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""Generate independent SDR fixtures, including an incompatible 4:2:2 witness."""

import argparse
from pathlib import Path
import subprocess


CASES = (
    ("probe720", "1280x720", 12, 1, "yuv420p"),
    ("probe1080", "1920x1080", 12, 1, "yuv420p"),
    ("short720", "1280x720", 24, 3, "yuv420p"),
    ("scenes1080", "1920x1080", 24, 13, "yuv420p"),
    ("professional422", "320x192", 24, 2, "yuv422p10le"),
)


def generate(directory, ffmpeg):
    directory.mkdir()
    manifest = ["id\tgroup\tpath\tprofile\tcohort"]
    for name, dimensions, rate, duration, pixels in CASES:
        output = directory / (name + ".mkv")
        picture = f"testsrc2=size={dimensions}:rate={rate}"
        if name == "scenes1080":
            # Contrast, movement and scene changes across the excerpt positions.
            picture += ",hue=h='45*floor(t/4)'"
        subprocess.run([str(ffmpeg), "-nostdin", "-v", "error", "-n", "-f", "lavfi", "-i", picture,
                        "-t", str(duration), "-vf", f"format={pixels},setsar=1,"
                        "setparams=range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709",
                        "-c:v", "ffv1", "-threads", "4", "-color_range", "tv",
                        "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709",
                        "-f", "matroska", str(output)], check=True, timeout=600)
        cohort = "probe" if name.startswith("probe") else "reserve"
        manifest.append(f"{name}\t{name}\t{output.name}\t{pixels}-{dimensions}\t{cohort}")
    (directory / "corpus.tsv").write_text("\n".join(manifest) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--ffmpeg", type=Path, required=True)
    args = parser.parse_args()
    generate(args.directory.resolve(), args.ffmpeg.resolve())
