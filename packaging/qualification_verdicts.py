#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Generate the two real-media refusal fixtures used to qualify the installable app."""

import argparse
import subprocess
from pathlib import Path


QUALITY_SOURCE = "ondes-qualification.mkv"
SIZE_SOURCE = "compact-qualification.mkv"
BT709 = "format=yuv420p,setparams=range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709,setsar=1"
WAVES = ("nullsrc=s=640x360:r=10,geq=lum='110+75*sin(X/15+N/27)+16*cos(Y/11+N/17)'"
         ":cb='128+24*cos(Y/12+N/16)':cr='128+34*sin(X/16+N/23)',scale=1920x1080:flags=bicubic")


def prepare_refusal_sources(directory, ffmpeg):
    directory.mkdir()
    fixtures = (
        (QUALITY_SOURCE, WAVES, 40, ("-c:v", "ffv1")),
        (SIZE_SOURCE, "testsrc2=size=320x180:rate=25", 100,
         ("-c:v", "libaom-av1", "-cpu-used", "8", "-crf", "59", "-b:v", "0")),
    )
    for name, video, frames, encoding in fixtures:
        subprocess.run([ffmpeg, "-nostdin", "-v", "error", "-n", "-filter_threads", "1", "-f", "lavfi", "-i",
                        f"{video},{BT709}", "-frames:v", str(frames), "-threads", "2", *encoding, directory / name],
                       check=True, timeout=90)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="New directory for the two fixtures")
    parser.add_argument("--ffmpeg", required=True, type=Path, help="Bundled Slimdeo FFmpeg executable")
    args = parser.parse_args()
    prepare_refusal_sources(args.directory.resolve(), args.ffmpeg.resolve(strict=True))
