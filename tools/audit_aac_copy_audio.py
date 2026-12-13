#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Independently audit the decoded stereo signal and video-relative AAC timeline."""

import argparse
import csv
import hashlib
import json
import subprocess
import sys
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from fractions import Fraction
from pathlib import Path


@dataclass(frozen=True)
class Audio:
    rate: int
    time_base: Fraction
    video_origin: Fraction
    frames: tuple
    samples_per_channel: int
    sha256: str
    first_packet_duration: str


def json_report(ffprobe, path, *options):
    completed = subprocess.run([ffprobe, "-v", "error", *options, "-of", "json", str(path)],
                               check=True, capture_output=True, timeout=30)
    if completed.stderr:
        raise ValueError(f"ffprobe reported a media error for {path}: {completed.stderr.decode()}")
    return json.loads(completed.stdout)


def decoded_audio(ffmpeg, path):
    with tempfile.TemporaryFile() as raw_audio:
        subprocess.run([ffmpeg, "-nostdin", "-v", "error", "-xerror", "-err_detect", "explode", "-i", str(path),
                        "-map", "0:a:0", "-c:a", "pcm_f32le", "-f", "f32le", "pipe:1"],
                       check=True, stdout=raw_audio, timeout=30)
        length = raw_audio.tell()
        if length == 0 or length % 8:
            raise ValueError(f"Unexpected size of the decoded stereo samples for {path}: {length}")
        raw_audio.seek(0)
        return length // 8, hashlib.file_digest(raw_audio, "sha256").hexdigest()


def inspect(ffmpeg, ffprobe, path):
    report = json_report(ffprobe, path, "-err_detect", "explode", "-show_frames", "-show_entries",
                         "stream=index,codec_type,codec_name,profile,sample_rate,channels,channel_layout,time_base"
                         ":frame=stream_index,pts,nb_samples")
    video = next(row for row in report["streams"] if row["codec_type"] == "video")
    audio = next(row for row in report["streams"] if row["codec_type"] == "audio")
    if (audio["codec_name"], audio["profile"], audio["channels"], audio["channel_layout"]) != ("aac", "LC", 2, "stereo"):
        raise ValueError(f"Expected AAC LC stereo in {path}")
    video_frame = next(row for row in report["frames"] if row["stream_index"] == video["index"])
    origin = int(video_frame["pts"]) * Fraction(video["time_base"])
    base = Fraction(audio["time_base"])
    rate = int(audio["sample_rate"])
    audio_frames = [row for row in report["frames"] if row["stream_index"] == audio["index"]]
    frames = tuple((int(row["pts"]) * base - origin, int(row["nb_samples"])) for row in audio_frames)
    count, sha256 = decoded_audio(ffmpeg, path)
    if sum(samples for _, samples in frames) != count:
        raise ValueError(f"FFmpeg and ffprobe observed different decoded sample counts in {path}")
    packets = json_report(ffprobe, path, "-select_streams", "a:0", "-show_entries", "packet=duration")["packets"]
    return Audio(rate, base, origin, frames, count, sha256, str(packets[0].get("duration", "")))


FIELDS = ("family", "scene", "rate_hz", "source_first_packet_ticks", "candidate_first_packet_ticks",
          "source_samples_per_channel", "candidate_samples_per_channel", "source_pcm_sha256", "candidate_pcm_sha256",
          "source_a_start_ms", "candidate_a_start_ms", "source_a_end_ms", "candidate_a_end_ms",
          "max_frame_timestamp_delta_ms", "tolerance_ms", "timeline_matches", "pcm_matches", "audit_ms")


def milliseconds(seconds):
    return f"{1000 * float(seconds):.6f}"


def compare(ffmpeg, ffprobe, family, scene, source, candidate):
    start = time.monotonic()
    before = inspect(ffmpeg, ffprobe, source)
    after = inspect(ffmpeg, ffprobe, candidate)
    if before.rate != after.rate:
        raise ValueError(f"Sample rate changed in {family} {scene}")
    frames = list(zip(before.frames, after.frames))
    tolerance = min(max(before.time_base, after.time_base), Fraction(1, 1000))
    maximum_delta = max(abs(first[0] - second[0]) for first, second in frames)
    before_end = before.frames[-1][0] + Fraction(before.frames[-1][1], before.rate)
    after_end = after.frames[-1][0] + Fraction(after.frames[-1][1], after.rate)
    timeline = (len(before.frames) == len(after.frames) and maximum_delta <= tolerance
                and abs(before_end - after_end) <= tolerance
                and all(first[1] == second[1] for first, second in frames))
    same_pcm = (before.samples_per_channel == after.samples_per_channel and before.sha256 == after.sha256)
    return (family, scene, before.rate, before.first_packet_duration, after.first_packet_duration,
            before.samples_per_channel, after.samples_per_channel, before.sha256, after.sha256,
            milliseconds(before.frames[0][0]), milliseconds(after.frames[0][0]),
            milliseconds(before_end), milliseconds(after_end), milliseconds(maximum_delta), milliseconds(tolerance),
            str(timeline).lower(), str(same_pcm).lower(), milliseconds(time.monotonic() - start))


def corpus_pairs(source_directory, results):
    with (source_directory / "sources.tsv").open(encoding="utf-8", newline="") as manifest:
        sources = {(row["family"], row["scene"]): row["source"] for row in csv.DictReader(manifest, delimiter="\t")}
    with (results / "mesures.tsv").open(encoding="utf-8", newline="") as measurements:
        for row in csv.DictReader(measurements, delimiter="\t"):
            if row["outcome"] == "PUBLISHED":
                key = (row["family"], row["scene"])
                yield (*key, source_directory / sources[key], results / ("-".join(key) + ".mkv"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--ffprobe", default="ffprobe")
    commands = parser.add_subparsers(dest="command", required=True)
    pair_parser = commands.add_parser("pair", help="Audit one source and an arbitrary encoded candidate")
    pair_parser.add_argument("source", type=Path)
    pair_parser.add_argument("candidate", type=Path)
    corpus_parser = commands.add_parser("corpus", help="Audit all publications in a MeasureMkvSize result folder")
    corpus_parser.add_argument("split", type=Path)
    corpus_parser.add_argument("results", type=Path)
    corpus_parser.add_argument("--workers", type=int, default=2)
    args = parser.parse_args()
    writer = csv.writer(sys.stdout, delimiter="\t", lineterminator="\n")
    writer.writerow(FIELDS)
    if args.command == "pair":
        writer.writerow(compare(args.ffmpeg, args.ffprobe, "pair", args.source.stem, args.source, args.candidate))
    else:
        with ThreadPoolExecutor(max_workers=args.workers) as executor:
            pending = [executor.submit(compare, args.ffmpeg, args.ffprobe, *pair)
                       for pair in corpus_pairs(args.split, args.results)]
            for result in pending:
                row = result.result()
                writer.writerow(row)
                if row[-3:-1] != ("true", "true"):
                    raise ValueError(f"Published output changed the decoded AAC signal or timing: {row[:2]}")


if __name__ == "__main__":
    main()
