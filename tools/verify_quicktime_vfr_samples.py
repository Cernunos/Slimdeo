#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Prove that each analysis reference presents the expected portrait frames and timestamps."""

import argparse
from fractions import Fraction
from pathlib import Path

from verify_pixel_mett_outputs import probe_json, require, run, track
from verify_quicktime_display_outputs import DISPLAY_FILTER, input_arguments, normalization, video_frames


def read_frames(ffmpeg, ffprobe, path, *, source=False):
    filters = normalization(True)
    if source:
        filters += "," + DISPLAY_FILTER
    fingerprints = run([ffmpeg, "-nostdin", "-v", "error", "-xerror", *input_arguments(path, False),
                        "-map", "0:v:0", "-vf", filters, "-c:v", "rawvideo", "-threads:v", "1",
                        "-fps_mode", "passthrough", "-f", "framehash", "-hash", "sha256", "-"]).decode("ascii")
    hashes = [line.rsplit(",", 1)[1].strip() for line in fingerprints.splitlines() if not line.startswith("#")]
    video = track(probe_json(ffprobe, path, "-show_streams")["streams"], "video")
    return list(zip((pts for pts, _ in video_frames(ffprobe, path, video)), hashes, strict=True))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path, help="the synthetic changing-density fixture")
    parser.add_argument("references", type=Path, help="the output directory of ExtractQuickTimeSampleReferences")
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--ffprobe", default="ffprobe")
    args = parser.parse_args()
    source = read_frames(args.ffmpeg, args.ffprobe, args.source, source=True)
    print("reference_offset_ms\tframes\tlast_pts_ms\tmax_timing_drift_ms")
    for milliseconds in (0, 4600, 9200):
        start = Fraction(milliseconds, 1000)
        actual = read_frames(args.ffmpeg, args.ffprobe, args.references / f"reference-{milliseconds}.mkv")
        expected = [(pts - start, digest) for pts, digest in source if start <= pts < start + 3]
        require(actual == expected, f"The portrait pixels or frame times changed in the reference at {milliseconds} ms")
        print(milliseconds, len(actual), int(actual[-1][0] * 1000), 0, sep="\t")


if __name__ == "__main__":
    main()
