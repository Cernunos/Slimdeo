#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""Generate the frozen synthetic MP4 corpus for bounded local analysis."""

import argparse
import csv
import hashlib
import json
import subprocess
import tempfile
from dataclasses import dataclass
from fractions import Fraction
from pathlib import Path


GIB = 1024 ** 3


@dataclass(frozen=True)
class Case:
    id: str
    seconds: int
    dimensions: str
    frame_rate: int
    filter: str
    crf: int
    audio: bool = False
    integral_check: bool = False
    minimum_video_bytes: int = 0


DEVELOPMENT = (
    Case("dev-motion", 24, "640x360", 12, "vflip,hue=h=73", 13),
    Case("dev-aac", 36, "640x360", 15, "hue=h=201", 15, audio=True),
)

# Fixed before measuring. The 30-minute case also needs a full replay if its two analyses diverge.
RESERVE = (
    Case("r03-muet", 180, "640x360", 10, "hflip,hue=h=19+0.12*t", 12, integral_check=True),
    Case("r10-aac", 600, "960x540", 15, "hue=h=115-0.09*t", 15, audio=True, integral_check=True),
    Case("r30-muet", 1800, "1280x720", 20, "hue=h=25+0.07*t", 20, minimum_video_bytes=GIB + 1),
)


def run(executable, *args):
    subprocess.run([executable, "-hide_banner", "-loglevel", "error", "-nostdin", "-y", *args], check=True)


def video(ffmpeg, case, output):
    gop = str(case.frame_rate * 2)
    run(ffmpeg, "-filter_threads", "1", "-f", "lavfi", "-i", f"testsrc2=size={case.dimensions}:rate={case.frame_rate}",
        "-vf", case.filter, "-frames:v", str(case.seconds * case.frame_rate), "-an",
        "-c:v", "libx264", "-threads:v", "3", "-preset", "ultrafast", "-crf", str(case.crf),
        "-g", gop, "-keyint_min", gop, "-sc_threshold", "0", "-pix_fmt", "yuv420p",
        "-color_range", "tv", "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709",
        "-x264-params", "colorprim=bt709:transfer=bt709:colormatrix=bt709:fullrange=off",
        "-movflags", "+faststart", "-use_editlist", "0", output)


def aac(ffmpeg, path, seconds):
    sample_rate = 48000
    # Admit an integral number of AAC access units, starting from the first packet of the ADTS stream.
    packets = (sample_rate * seconds + 512) // 1024
    run(ffmpeg, "-f", "lavfi", "-i", "aevalsrc=0.1*sin(2*PI*440*t)|0.1*sin(2*PI*523*t):s=48000:c=stereo",
        "-frames:a", str(packets), "-c:a", "aac", "-profile:a", "aac_low", "-b:a", "128k", "-f", "adts", path)


def encode(ffmpeg, case, output):
    if not case.audio:
        video(ffmpeg, case, output)
        return
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        images = Path(temp, "video.mp4")
        sound = Path(temp, "audio.aac")
        video(ffmpeg, case, images)
        aac(ffmpeg, sound, case.seconds)
        run(ffmpeg, "-i", images, "-i", sound, "-map", "0:v:0", "-map", "1:a:0", "-c", "copy",
            "-movflags", "+faststart", "-use_editlist", "0", output)


def probe(ffprobe, path):
    return json.loads(subprocess.check_output([ffprobe, "-v", "error", "-show_streams", "-of", "json", path]))["streams"]


def packet_bytes(ffprobe, path):
    sizes = subprocess.check_output([ffprobe, "-v", "error", "-select_streams", "v:0", "-show_packets",
                                    "-show_entries", "packet=size", "-of", "csv=p=0", path])
    return sum(int(line.strip().strip(b",")) for line in sizes.splitlines() if line.strip())


def validate_video(track, case):
    dimensions = f'{track["width"]}x{track["height"]}'
    valid = (track["codec_name"] == "h264" and track["pix_fmt"] == "yuv420p"
             and track["field_order"] == "progressive" and dimensions == case.dimensions
             and track["color_range"] == "tv" and track["color_space"] == "bt709"
             and track["color_primaries"] == "bt709" and track["color_transfer"] == "bt709"
             and track["start_pts"] == 0 and Fraction(track["avg_frame_rate"]) == case.frame_rate
             and int(track["nb_frames"]) == case.seconds * case.frame_rate
             and Fraction(track["time_base"]) * track["duration_ts"] == case.seconds)
    if not valid:
        raise ValueError(f"{case.id} does not match the announced video profile")


def describe(ffprobe, case, path):
    streams = probe(ffprobe, path)
    expected = ["video", "audio"] if case.audio else ["video"]
    if [track["codec_type"] for track in streams] != expected:
        raise ValueError(f"{case.id} does not have the announced tracks")
    validate_video(streams[0], case)
    if case.audio:
        track = streams[1]
        if (track["codec_name"], track["profile"], track["channels"], track["sample_rate"], track["start_pts"]) != (
                "aac", "LC", 2, "48000", 0):
            raise ValueError(f"{case.id} does not have the announced AAC LC track")
    attributes = path.stat()
    allocated = attributes.st_blocks * 512 if hasattr(attributes, "st_blocks") else None
    payload = packet_bytes(ffprobe, path)
    if payload < case.minimum_video_bytes or (allocated is not None and allocated < case.minimum_video_bytes):
        raise ValueError(f"{case.id} needs more than 1 GiB of real H.264 packets and allocated storage")
    with path.open("rb") as source:
        digest = hashlib.file_digest(source, "sha256").hexdigest()
    return (case.id, path.name, "COPY" if case.audio else "AUTO", case.seconds, case.dimensions,
            case.frame_rate, case.seconds * case.frame_rate, attributes.st_size, payload, allocated or "N/A", digest,
            "yes" if case.integral_check else "on divergence")


def write_tsv(path, header, rows):
    pending = path.with_suffix(".pending")
    with pending.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.writer(stream, delimiter="\t", lineterminator="\n")
        writer.writerow(header)
        writer.writerows(rows)
    pending.replace(path)


def generate(ffmpeg, ffprobe, output, cases, group):
    output.mkdir(parents=True, exist_ok=True)
    listed = []
    for case in cases:
        path = output / f"{case.id}.mp4"
        pending = output / f"{case.id}.pending.mp4"
        if path.exists() or pending.exists():
            raise FileExistsError(f"Use a fresh destination or select an unbuilt group: {path}")
        try:
            encode(ffmpeg, case, pending)
            row = describe(ffprobe, case, pending)
            pending.replace(path)
        finally:
            pending.unlink(missing_ok=True)
        listed.append((row[0], path.name, *row[2:]))
        write_tsv(output / f"{group}.tsv", ("id", "path", "audio_mode"), (r[:3] for r in listed))
        write_tsv(output / "inventory.tsv",
                  ("id", "path", "audio_mode", "duration_s", "dimensions", "fps", "video_frames", "file_bytes",
                   "video_packet_bytes", "allocated_bytes", "sha256", "integral_check"), listed)
        print(f"{case.id}\t{row[7]} bytes\t{row[8]} video packet bytes", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--ffprobe", default="ffprobe")
    parser.add_argument("--group", choices=("all", "development", "reserve"), default="all")
    args = parser.parse_args()
    if args.group in ("all", "development"):
        generate(args.ffmpeg, args.ffprobe, args.output / "dev", DEVELOPMENT, "development")
    if args.group in ("all", "reserve"):
        generate(args.ffmpeg, args.ffprobe, args.output, RESERVE, "reserve")


if __name__ == "__main__":
    main()
