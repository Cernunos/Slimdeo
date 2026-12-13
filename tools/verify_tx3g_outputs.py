#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Check S_TEXT/UTF8 publications against the timed text samples and generated cue manifest."""

import argparse
import csv
import hashlib
import json
from fractions import Fraction
from pathlib import Path

from verify_pixel_mett_outputs import (MAX_DRIFT, VIDEO_SIGNAL, audio_frames, pcm_digest, probe_json, require,
                                       sha256, track, video_frames)


def packets(ffprobe, path):
    report = probe_json(ffprobe, path, "-select_streams", "s:0", "-show_packets", "-show_data", "-show_data_hash", "SHA256")
    return report["packets"]


def unpack_dump(dump):
    # ffprobe prints sixteen bytes into the first 39 columns after the offset.
    return b"".join(bytes.fromhex(line[10:49]) for line in dump.strip("\n").splitlines())


def subtitle_cues(ffprobe, path, track_info, video_start, original):
    clock = Fraction(track_info["time_base"])
    cues = []
    clears = 0
    contents = path.read_bytes() if original else None
    for packet in packets(ffprobe, path):
        size = int(packet["size"])
        payload = unpack_dump(packet["data"])
        require(size == len(payload) and packet["data_hash"] == "SHA256:" + hashlib.sha256(payload).hexdigest(),
                "Subtitle packet dump and hash differ")
        if original:
            offset = int(packet["pos"])
            require(contents[offset:offset + size] == payload, "Original tx3g sample differs at its declared byte position")
            length = int.from_bytes(payload[:2], "big")
            require(size == 2 + length, "Expected plain tx3g without modifiers")
            if length == 0:
                clears += 1
                continue
            payload = payload[2:]
        start = int(packet["pts"]) * clock - video_start
        end = start + int(packet["duration"]) * clock
        cues.append((start, end, payload.decode("utf-8")))
    return cues, clears


def verify_subtitles(ffprobe, source, output, source_text, output_text, source_start, output_start, fixture):
    require(source_text["codec_name"] == "mov_text" and source_text["codec_tag_string"] == "tx3g"
            and output_text["codec_name"] == "subrip", "Expected a native Matroska S_TEXT/UTF8 track")
    with output.open("rb") as candidate:
        require(candidate.read(65536).count(b"\x86\x8bS_TEXT/UTF8") == 1,
                "Missing Matroska CodecID element for the UTF-8 track")
    language_before = source_text.get("tags", {}).get("language", "und")
    language_after = output_text.get("tags", {}).get("language", "und")
    require(language_before == language_after == fixture["language"], "Subtitle track language changed")
    require(source_text["disposition"] == output_text["disposition"], "Subtitle track dispositions changed")
    expected = [(Fraction(cue["start_ms"], 1000), Fraction(cue["end_ms"], 1000), cue["text"])
                for cue in json.loads(fixture["cues_json"])]
    before, clears = subtitle_cues(ffprobe, source, source_text, source_start, True)
    after, output_clears = subtitle_cues(ffprobe, output, output_text, output_start, False)
    require(before == expected and clears >= 1 and output_clears == 0,
            "Input cue text, timeline or clear packets differ from the synthetic stimulus")
    require(len(after) == len(before)
            and all(a[2] == b[2] and abs(a[0] - b[0]) <= MAX_DRIFT and abs(a[1] - b[1]) <= MAX_DRIFT
                    for a, b in zip(before, after)), "Matroska cue bytes or timeline changed")
    return len(after), clears


def verify_publication(ffmpeg, ffprobe, source, output, fixture, row):
    original = probe_json(ffprobe, source, "-show_streams")["streams"]
    converted = probe_json(ffprobe, output, "-show_streams")["streams"]
    require(len(original) == len(converted) == 3, "Expected exactly video, audio and subtitle tracks")
    source_video = track(original, "video")
    output_video = track(converted, "video")
    source_audio = track(original, "audio")
    output_audio = track(converted, "audio")
    require(source_video["codec_name"] == "h264" and source_video["codec_tag_string"] == "avc1"
            and source_video["profile"] == "High" and Fraction(source_video["r_frame_rate"]) == Fraction(fixture["cadence"]),
            "Expected H.264 High avc1 with the generated cadence")
    expected_signal = {key: source_video.get(key) for key in VIDEO_SIGNAL}
    if expected_signal["color_range"] is None and source_video["pix_fmt"] == "yuv420p":
        # This fixture's implicit H.264 limited range is explicit in the AV1 bitstream.
        expected_signal["color_range"] = "tv"
    require(output_video["codec_name"] == "av1" and output_video["pix_fmt"] == "yuv420p"
            and all(expected == output_video.get(key) for key, expected in expected_signal.items()),
            "Picture signal changed")
    require(source_audio["codec_name"] == "aac" and source_audio["profile"] == "LC"
            and output_audio["codec_name"] == "flac" and output_audio["bits_per_raw_sample"] == "24"
            and all(t["channels"] == 2 and t["sample_rate"] == "48000" and t["channel_layout"] == "stereo"
                    for t in (source_audio, output_audio)), "Expected AAC LC and FLAC 24-bit at stereo 48 kHz")
    source_pts = video_frames(ffprobe, source, source_video)
    output_pts = video_frames(ffprobe, output, output_video)
    require(len(source_pts) == len(output_pts) and all(abs((a - source_pts[0]) - (b - output_pts[0])) <= MAX_DRIFT
                                                       for a, b in zip(source_pts, output_pts)),
            "Decoded video frame count or timeline differs")
    start_a, samples_a = audio_frames(ffprobe, source, source_audio, True)
    start_b, samples_b = audio_frames(ffprobe, output, output_audio, False)
    require(samples_a == samples_b and abs((start_a - source_pts[0]) - (start_b - output_pts[0])) <= MAX_DRIFT
            and pcm_digest(ffmpeg, source, samples_a) == pcm_digest(ffmpeg, output),
            "Stereo audio samples or video-relative timing differ")
    count, clears = verify_subtitles(ffprobe, source, output, track(original, "subtitle"), track(converted, "subtitle"),
                                      source_pts[0], output_pts[0], fixture)
    require(output.stat().st_size < source.stat().st_size and Fraction(row["vmaf_full"]) >= 95,
            "Strict size gain and integral VMAF are required")
    print(row["file"], len(source_pts), samples_a, count, clears, sep="\t")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("corpus", type=Path, help="directory containing sources.csv and the groups")
    parser.add_argument("group", help="group name in the source manifest")
    parser.add_argument("outputs", type=Path, help="output directory from MeasureTimedMovProfiles")
    parser.add_argument("measurements", type=Path, help="TSV from MeasureTimedMovProfiles")
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--ffprobe", default="ffprobe")
    args = parser.parse_args()
    with (args.corpus / "sources.csv").open(encoding="utf-8", newline="") as manifest:
        fixtures = {row["file"]: row for row in csv.DictReader(manifest) if row["group"] == args.group}
    with args.measurements.open(encoding="utf-8", newline="") as results:
        rows = list(csv.DictReader(results, delimiter="\t"))
    require(fixtures and sorted(row["file"] for row in rows) == sorted(fixtures), "Bench and frozen corpus differ")
    occupied = sha256(args.outputs / "occupied.mkv")
    print("file\tvideo_frames\taudio_samples_per_channel\tsubtitle_cues\tsource_clear_samples")
    for row in rows:
        fixture = fixtures[row["file"]]
        source = args.corpus / args.group / row["file"]
        output = args.outputs / f"{source.stem}-qualified.mkv"
        require(sha256(source) == row["source_sha256"] == fixture["sha256"] and occupied == row["occupied_sha256"],
                "Protected source or occupied destination differs")
        if row["conversion"] == "PUBLISHED":
            require(sha256(output) == row["output_sha256"], "Published output digest differs")
            verify_publication(args.ffmpeg, args.ffprobe, source, output, fixture, row)
        else:
            require(not output.exists(), "A rejected candidate produced an output")


if __name__ == "__main__":
    main()
