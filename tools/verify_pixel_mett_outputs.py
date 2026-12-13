#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Check bench publications with independent FFmpeg commands and ZIP reads."""

import argparse
import csv
import hashlib
import json
import subprocess
import tempfile
from fractions import Fraction
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

from generate_pixel_mett_corpus import atom, atoms


MAX_DRIFT = Fraction(1, 1000)
VIDEO_SIGNAL = ("width", "height", "color_primaries", "color_transfer", "color_space", "color_range")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def run(command):
    result = subprocess.run(command, capture_output=True, check=True, timeout=120)
    require(not result.stderr, result.stderr.decode(errors="replace"))
    return result.stdout


def probe_json(ffprobe, path, *options):
    return json.loads(run([ffprobe, "-v", "error", *options, "-of", "json", "-i", str(path)]))


def track(streams, kind):
    tracks = [stream for stream in streams if stream["codec_type"] == kind]
    require(len(tracks) == 1, f"Expected one {kind} track")
    return tracks[0]


def video_frames(ffprobe, path, track_info):
    rows = probe_json(ffprobe, path, "-select_streams", "v:0", "-show_frames", "-show_entries",
                      "frame=best_effort_timestamp,interlaced_frame")["frames"]
    require(rows and all(row["interlaced_frame"] == 0 for row in rows), "Expected fully decoded progressive frames")
    scale = Fraction(track_info["time_base"])
    return [int(row["best_effort_timestamp"]) * scale for row in rows]


def audio_frames(ffprobe, path, track_info, unpadded_aac):
    rows = probe_json(ffprobe, path, "-select_streams", "a:0", "-show_frames", "-show_entries",
                      "frame=pts,nb_samples,duration")["frames"]
    scale = Fraction(track_info["time_base"])
    rate = int(track_info["sample_rate"])
    start = int(rows[0]["pts"]) * scale
    samples = 0
    for row in rows:
        pts = int(row["pts"]) * scale
        require(abs(pts - start - Fraction(samples, rate)) <= MAX_DRIFT, "Discontinuous audio clock")
        samples += row["nb_samples"]
    last = rows[-1]
    if unpadded_aac and "duration" in last:
        presented = scale * int(last["duration"]) * rate
        require(presented.denominator == 1 and 0 < presented <= last["nb_samples"], "Invalid AAC final duration")
        samples += int(presented) - last["nb_samples"]
    return start, samples


def pcm_digest(ffmpeg, path, samples=None):
    trim = ["-af", f"atrim=end_sample={samples}"] if samples is not None else []
    return run([ffmpeg, "-v", "error", "-nostdin", "-xerror", "-i", str(path), "-map", "0:a:0", *trim,
                "-dither_method", "none", "-c:a", "pcm_s24le", "-f", "hash", "-hash", "SHA256", "-"]).strip()


def packet_xml(ffprobe, path, ignore_edits):
    edit_options = ["-ignore_editlist", "1"] if ignore_edits else []
    data_options = [] if ignore_edits else ["-show_data"]
    return run([ffprobe, "-v", "error", "-show_optional_fields", "always", *edit_options,
                "-select_streams", "d", "-show_streams", "-show_packets", *data_options,
                "-show_data_hash", "SHA256", "-of", "xml", "-i", str(path)])


def packets_by_track(document, video_start, source_bytes):
    xml = ElementTree.fromstring(document)
    streams = {int(row.get("index")): row for row in xml.findall("./streams/stream")}
    first = {}
    counts = dict.fromkeys(streams, 0)
    for packet in xml.findall("./packets/packet"):
        index = int(packet.get("stream_index"))
        counts[index] += 1
        offset, size = int(packet.get("pos")), int(packet.get("size"))
        require(offset >= 0 and size > 0 and offset + size <= len(source_bytes), "Packet is outside the source file")
        digest = hashlib.sha256(source_bytes[offset:offset + size]).hexdigest()
        require(packet.get("data_hash") == f"SHA256:{digest}", "Archived packet hash differs from original bytes")
        pts = int(packet.get("pts")) * Fraction(streams[index].get("time_base"))
        if index not in first:
            first[index] = (pts - video_start) * 1000
    require(len(counts) == 2 and set(counts.values()) == {3}, "Expected two tracks of exactly three data samples")
    return sorted(first.values()), sum(counts.values())


def verify_archive(ffmpeg, ffprobe, source, output, video_start, fixture):
    with tempfile.TemporaryDirectory() as work:
        path = Path(work) / "camera.zip"
        run([ffmpeg, "-v", "error", "-nostdin", "-xerror", "-dump_attachment:t:0", str(path), "-i", str(output),
             "-map", "0:v:0", "-c:v", "copy", "-frames:v", "0", "-f", "null", "-"])
        with ZipFile(path) as archive:
            source_bytes = source.read_bytes()
            original_mp4 = next(atom(kind, body) for kind, body in atoms(source_bytes) if kind == b"moov")
            require(archive.read("source-mp4-moov.mp4box") == original_mp4, "Original MP4 moov bytes differ")
            movie = ElementTree.fromstring(archive.read("source-metadata.xml"))
            reference = movie.find("./streams/stream[@codec_type='video']")
            require(int(reference.get("start_pts")) * Fraction(reference.get("time_base")) == video_start,
                    "Archived video reference clock differs from first decoded frame")
            presented = packet_xml(ffprobe, source, False)
            raw = packet_xml(ffprobe, source, True)
            require(archive.read("data-tracks.xml") == presented, "Presented packet report differs")
            require(archive.read("data-tracks-unedited.xml") == raw, "Unedited packet report differs")
            starts, count = packets_by_track(presented, video_start, source_bytes)
            require(starts == [int(fixture["first_start_ms"]), int(fixture["second_start_ms"])],
                    f"Expected video-relative data track origins, observed {starts}")
            require(packets_by_track(raw, Fraction(0), source_bytes)[0] == [0, 0],
                    "Expected unedited media track origins at zero")
            return count, path.stat().st_size


def verify_publication(ffmpeg, ffprobe, source, output, fixture, row):
    original = probe_json(ffprobe, source, "-show_streams")["streams"]
    converted = probe_json(ffprobe, output, "-show_streams")["streams"]
    source_video = track(original, "video")
    output_video = track(converted, "video")
    source_audio = track(original, "audio")
    output_audio = track(converted, "audio")
    kinds = [entry["codec_type"] for entry in original]
    expected_order = ["data", "audio", "video", "data"] if fixture["metadata_first"] == "True" else [
        "video", "audio", "data", "data"]
    require(kinds == expected_order and all(entry.get("codec_tag_string") == "mett" for entry in original
                                            if entry["codec_type"] == "data"), "Unexpected source layout")
    require(source_video["codec_name"] == "hevc" and source_video["codec_tag_string"] == "hvc1"
            and source_video["profile"] == "Main" and source_video["pix_fmt"] in ("yuvj420p", "yuv420p")
            and source_video["color_range"] == "pc"
            and all(source_video[key] == "bt709" for key in ("color_primaries", "color_transfer", "color_space"))
            and Fraction(source_video["r_frame_rate"]) == Fraction(fixture["cadence"]),
            "Expected HEVC Main hvc1 with the generated cadence")
    require(output_video["codec_name"] == "av1" and output_video["pix_fmt"] == "yuv420p"
            and all(source_video[key] == output_video[key] for key in VIDEO_SIGNAL), "Picture signal changed")
    require(len(converted) == 3 and track(converted, "attachment")["tags"]["filename"] == "slimdeo-camera-data.zip",
            "Missing or unexpected tracks in Matroska")
    require(source_audio["codec_name"] == "aac" and source_audio["profile"] == "LC"
            and output_audio["codec_name"] == "flac" and output_audio["bits_per_raw_sample"] == "24"
            and all(t["channels"] == 2 and t["sample_rate"] == "48000" and t["channel_layout"] == "stereo"
                    for t in (source_audio, output_audio)),
            "Expected AAC LC and FLAC 24-bit at stereo 48 kHz")
    source_pts = video_frames(ffprobe, source, source_video)
    output_pts = video_frames(ffprobe, output, output_video)
    require(len(source_pts) == len(output_pts) and all(abs((a - source_pts[0]) - (b - output_pts[0])) <= MAX_DRIFT
                                                       for a, b in zip(source_pts, output_pts)),
            "Decoded video frame count or timeline differs")
    start_a, samples_a = audio_frames(ffprobe, source, source_audio, True)
    start_b, samples_b = audio_frames(ffprobe, output, output_audio, False)
    require(samples_a == samples_b and abs((start_a - source_pts[0]) - (start_b - output_pts[0])) <= MAX_DRIFT
            and pcm_digest(ffmpeg, source, samples_a) == pcm_digest(ffmpeg, output),
            "Audio samples or video-relative timing differ")
    require(output.stat().st_size < source.stat().st_size and Fraction(row["vmaf_full"]) >= 95,
            "Strict size gain and integral VMAF are required")
    packets, archive_bytes = verify_archive(ffmpeg, ffprobe, source, output, source_pts[0], fixture)
    print(row["file"], len(source_pts), samples_a, packets, archive_bytes, sep="\t")


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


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
    print("file\tvideo_frames\taudio_samples_per_channel\tmetadata_packets\tarchive_bytes")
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
