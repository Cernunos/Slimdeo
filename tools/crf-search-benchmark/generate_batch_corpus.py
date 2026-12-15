#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Generate a small public corpus for paired through-batch measurements."""

import argparse
import csv
from dataclasses import dataclass
from pathlib import Path
import subprocess


BT709 = ("-color_range", "tv", "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709")
H264 = ("-c:v", "libx264", "-preset", "ultrafast", "-crf", "12", "-g", "24", "-bf", "0")
HEVC = ("-c:v", "libx265", "-preset", "ultrafast", "-tag:v", "hvc1",
        "-x265-params", "pools=none:frame-threads=1:bframes=0:keyint=24:info=0:log-level=error")
FFV1 = ("-c:v", "ffv1", "-level", "3")


@dataclass(frozen=True)
class Fixture:
    identifier: str
    profile: str
    cohort: str
    extension: str
    frames: int
    video: str
    encoder: tuple[str, ...]
    pixel_format: str = "yuv420p"
    audio_hz: int | None = None


# Each generated scene belongs to its own capture group. The 13-second scene
# changes complexity across Slimdeo's three excerpt positions.
FIXTURES = (
    Fixture("public-h264-motion", "h264-sdr-420", "calibration", "mp4", 72,
            "testsrc2=s=160x96:r=24,hflip", H264),
    Fixture("public-hevc-grain", "hevc-sdr-420", "calibration", "mp4", 96,
            "smptebars=s=160x96:r=24,noise=alls=14:allf=t+u:all_seed=137", (*HEVC, "-crf", "14")),
    Fixture("public-422-bars", "ffv1-sdr-422-10bit", "calibration", "mkv", 72,
            "color=c=0x28466a:s=160x96:r=24,drawgrid=w=16:h=16:t=1:c=yellow",
            FFV1, "yuv422p10le"),
    Fixture("public-h264-scenes", "h264-sdr-420", "reserve", "mp4", 312,
            "testsrc2=s=160x96:r=24,drawbox=x=5:y=7:w=60:h=46:c=blue:t=fill:enable='between(t,4,9)',"
            "noise=alls=24:allf=t+u:all_seed=503:enable='lt(t,4)+gte(t,9)'", H264),
    Fixture("public-hevc-compact", "hevc-sdr-420", "reserve", "mp4", 96,
            "color=c=0x4e627c:s=160x96:r=24,drawgrid=w=40:h=32:t=1:c=white@0.22",
            (*HEVC, "-crf", "38")),
    Fixture("public-422-camera", "ffv1-sdr-422-10bit", "reserve", "mp4", 96,
            "testsrc2=s=160x96:r=24,drawbox=x=19:y=31:w=52:h=18:c=orange:t=fill",
            (*FFV1, "-strict", "experimental", "-timecode", "00:01:02:03",
             "-c:a", "pcm_s16le", "-ac", "2"), "yuv422p10le", 613),
)


def generate_source(directory, ffmpeg, fixture):
    source = directory / f"{fixture.identifier}.{fixture.extension}"
    video = (f"{fixture.video},format={fixture.pixel_format},setsar=1,"
             "setparams=range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709")
    command = [ffmpeg, "-nostdin", "-v", "error", "-n", "-filter_threads", "1",
               "-f", "lavfi", "-i", video]
    if fixture.audio_hz is not None:
        # All sources use 24 frames per second and an integer duration.
        command.extend(["-f", "lavfi", "-i",
                        f"sine=frequency={fixture.audio_hz}:sample_rate=48000:duration={fixture.frames // 24}"])
    command.extend(["-frames:v", str(fixture.frames), "-pix_fmt", fixture.pixel_format, "-threads:v", "1",
                    "-fflags", "+bitexact", *BT709, *fixture.encoder, source])
    subprocess.run(command, check=True, timeout=90)
    return source.name


def generate(directory, ffmpeg):
    directory.mkdir()
    rows = []
    for fixture in FIXTURES:
        source = generate_source(directory, ffmpeg, fixture)
        rows.append((fixture.identifier, fixture.identifier, source, fixture.profile, fixture.cohort))
    with (directory / "corpus.tsv").open("x", encoding="utf-8", newline="") as output:
        manifest = csv.writer(output, delimiter="\t", lineterminator="\n")
        manifest.writerow(("id", "group", "path", "profile", "cohort"))
        manifest.writerows(rows)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="new directory for generated sources and their manifest")
    parser.add_argument("--ffmpeg", default="ffmpeg", help="qualified FFmpeg executable (defaults to PATH)")
    args = parser.parse_args()
    generate(args.directory.resolve(), args.ffmpeg)


if __name__ == "__main__":
    main()
