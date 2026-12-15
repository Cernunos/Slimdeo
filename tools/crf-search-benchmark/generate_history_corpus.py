#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Generate independent synthetic capture groups for the chronological CRF benchmark."""

import argparse
import csv
from pathlib import Path

from generate_batch_corpus import FFV1, H264, HEVC, Fixture, generate_source


CAMERA_422 = (*FFV1, "-strict", "experimental", "-timecode", "00:01:02:03",
              "-c:a", "pcm_s16le", "-ac", "2")
HEVC_REFERENCE = (*HEVC, "-crf", "10")

# List order is the simulated capture chronology. The source definitions differ
# within each compatible profile; no transformed copy serves as a second group.
FIXTURES = (
    Fixture("old-h264-wheel", "h264-sdr-420", "history", "mp4", 72,
            "testsrc=s=160x96:r=24", H264),
    Fixture("old-hevc-ramp", "hevc-sdr-420", "history", "mp4", 96,
            "yuvtestsrc=s=160x96:r=24", HEVC_REFERENCE),
    Fixture("old-422-bars", "ffv1-sdr-422-10bit", "history", "mp4", 72,
            "smptebars=s=160x96:r=24,drawbox=x=21:y=15:w=43:h=38:c=cyan:t=2",
            CAMERA_422, "yuv422p10le", 419),
    Fixture("old-h264-gradient", "h264-sdr-420", "history", "mp4", 96,
            "gradients=s=160x96:r=24:c0=navy:c1=gold:x0=13:y0=21:x1=92:y1=65:"
            "speed=0.07:seed=71,drawgrid=w=20:h=16:t=1:c=white@0.35", H264),
    Fixture("old-hevc-fractal", "hevc-sdr-420", "history", "mp4", 72,
            "mandelbrot=s=160x96:r=24:maxiter=96:start_scale=2:"
            "end_scale=0.9:end_pts=72", HEVC_REFERENCE),
    Fixture("old-422-luma", "ffv1-sdr-422-10bit", "history", "mp4", 96,
            "nullsrc=s=160x96:r=24,geq=lum='16+mod(3*X+2*Y+N,220)':"
            "cb='90+mod(X+N,48)':cr='95+mod(Y+2*N,52)'",
            CAMERA_422, "yuv422p10le", 533),
    Fixture("later-h264-scenes", "h264-sdr-420", "reserve", "mp4", 312,
            "testsrc2=s=160x96:r=24,drawbox=x=5:y=7:w=60:h=46:c=blue:t=fill:enable='between(t,4,9)',"
            "noise=alls=24:allf=t+u:all_seed=503:enable='lt(t,4)+gte(t,9)'", H264),
    Fixture("later-hevc-carpet", "hevc-sdr-420", "reserve", "mp4", 96,
            "sierpinski=s=160x96:r=24:jump=5:seed=313", HEVC_REFERENCE),
    Fixture("later-422-grid", "ffv1-sdr-422-10bit", "reserve", "mp4", 96,
            "smptehdbars=s=160x96:r=24,drawgrid=w=24:h=20:t=2:c=red@0.35",
            CAMERA_422, "yuv422p10le", 677),
    Fixture("later-h264-short", "h264-sdr-420", "reserve", "mp4", 48,
            "rgbtestsrc=s=160x96:r=24,drawbox=x=90:y=20:w=31:h=34:c=blue:t=3:"
            "enable='gte(t,1)'", H264),
    Fixture("later-hevc-compact", "hevc-sdr-420", "reserve", "mp4", 96,
            "color=c=0x4e627c:s=160x96:r=24,drawgrid=w=40:h=32:t=1:c=white@0.22",
            (*HEVC, "-crf", "38")),
    Fixture("later-h264-other-geometry", "h264-sdr-420-alt-geometry", "reserve", "mp4", 48,
            "cellauto=s=192x112:r=24:random_seed=91:rule=108", H264),
)


def write_tsv(path, header, rows):
    with path.open("x", encoding="utf-8", newline="") as output:
        writer = csv.writer(output, delimiter="\t", lineterminator="\n")
        writer.writerow(header)
        writer.writerows(rows)


def generate(directory, ffmpeg):
    directory.mkdir()
    media_rows = []
    chronology = []
    for order, fixture in enumerate(FIXTURES, start=1):
        source = generate_source(directory, ffmpeg, fixture)
        group = f"synthetic-capture-{order:02d}"
        media_rows.append((fixture.identifier, group, source, fixture.profile, fixture.cohort))
        chronology.append((group, order))
    write_tsv(directory / "corpus.tsv", ("id", "group", "path", "profile", "cohort"), media_rows)
    write_tsv(directory / "chronology.tsv", ("group", "capture_order"), chronology)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="new directory for generated sources and manifests")
    parser.add_argument("--ffmpeg", default="ffmpeg", help="qualified FFmpeg executable (defaults to PATH)")
    args = parser.parse_args()
    generate(args.directory.resolve(), args.ffmpeg)


if __name__ == "__main__":
    main()
