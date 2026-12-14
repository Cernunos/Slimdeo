#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Check physical portrait presentation, native tracks and archived QuickTime camera data."""

import argparse
import csv
import json
import subprocess
import tempfile
from fractions import Fraction
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

from generate_quicktime_display_corpus import CLOCKWISE_MATRIX, HEIGHT, WIDTH
from verify_pixel_mett_outputs import (MAX_DRIFT, VIDEO_SIGNAL, atom, atoms, audio_frames, packet_xml, packets_by_track,
                                       pcm_digest, probe_json, require, run, sha256, track)


RASTER = (WIDTH, HEIGHT)
DISPLAYED = (980, 1308)
CROP = {"crop_top": 50, "crop_bottom": 50, "crop_left": 66, "crop_right": 66}
DISPLAY_FILTER = "crop=1308:980:66:50:exact=1,transpose=clock"


def source_geometry(video):
    require((video["width"], video["height"]) == RASTER, "The source raster differs from the qualified profile")
    descriptors = {entry["side_data_type"]: entry for entry in video["side_data_list"]}
    require(len(video["side_data_list"]) == len(descriptors) == 2, "Expected separate cropping and display matrix")
    require(all(descriptors["Frame Cropping"][key] == value for key, value in CROP.items()),
            "Container margins differ from the qualified aperture")
    transform = descriptors["Display Matrix"]
    values = tuple(int(value) for row in transform["displaymatrix"].strip().splitlines()
                   for value in row.split(":", 1)[1].split())
    require(transform["rotation"] == -90 and values == CLOCKWISE_MATRIX, "Display rotation or translation differs")


def portrait_geometry(video):
    require((video["width"], video["height"]) == DISPLAYED, "The coded raster must be portrait")
    require(not any(entry["side_data_type"] in {"Frame Cropping", "Display Matrix"}
                    for entry in video.get("side_data_list", [])), "The portrait must not depend on the container")


def video_frames(ffprobe, path, video):
    frames = probe_json(ffprobe, path, "-select_streams", "v:0", "-show_frames", "-show_entries",
                        "frame=pts,duration,width,height,interlaced_frame")["frames"]
    dimensions = video["width"], video["height"]
    require(frames and all((frame["width"], frame["height"]) == dimensions and frame["interlaced_frame"] == 0
                           for frame in frames), "Decoded raster or scan order changed")
    time_base = Fraction(video["time_base"])
    return [(frame["pts"] * time_base, frame["duration"] * time_base) for frame in frames]


def compare_timing(source_frames, output_frames):
    require(len(source_frames) == len(output_frames), "Decoded frame count changed")
    source_start, output_start = source_frames[0][0], output_frames[0][0]
    offsets = [(abs((start_a - source_start) - (start_b - output_start)), abs(length_a - length_b))
               for (start_a, length_a), (start_b, length_b) in zip(source_frames, output_frames)]
    source_end = sum(source_frames[-1]) - source_start
    output_end = sum(output_frames[-1]) - output_start
    maximum = max(abs(source_end - output_end), *(max(pair) for pair in offsets))
    require(maximum <= MAX_DRIFT, "Decoded video start, duration or end drift exceeds one millisecond")
    return source_start, output_start, maximum


def inspect_timing(ffprobe, source, output, source_video, output_video):
    source_frames = video_frames(ffprobe, source, source_video)
    output_frames = video_frames(ffprobe, output, output_video)
    return len(source_frames), *compare_timing(source_frames, output_frames)


def input_arguments(path, automatic):
    return (["-apply_cropping", "all", "-autorotate"] if automatic else ["-apply_cropping", "codec", "-noautorotate"]) + [
        "-i", str(path.resolve())]


def normalization(full_range):
    return "scale=in_range=pc:out_range=pc,format=yuv420p" if full_range else "format=yuv420p"


def visible_frames(ffmpeg, path, filters, automatic):
    fingerprints = run([ffmpeg, "-nostdin", "-v", "error", "-xerror", *input_arguments(path, automatic),
                        "-map", "0:v:0", "-vf", filters, "-c:v", "rawvideo", "-threads:v", "1",
                        "-fps_mode", "passthrough", "-f", "framemd5", "-"]).decode("ascii").splitlines()
    dimensions = next(line.rsplit(":", 1)[1].strip() for line in fingerprints if line.startswith("#dimensions "))
    require(dimensions == "x".join(map(str, DISPLAYED)), "Automatically displayed dimensions differ from 980x1308")
    return [line.rsplit(",", 1)[1].strip() for line in fingerprints if line and not line.startswith("#")]


def measure_vmaf(ffmpeg, source, output, frame_count, full_range):
    # Align corresponding frames after comparing their original clocks independently.
    normal = normalization(full_range)
    filters = (f"[0:v]{normal},settb=1/25,setpts=N[dist];"
               f"[1:v]{normal},{DISPLAY_FILTER},settb=1/25,setpts=N[ref];"
               "[dist][ref]libvmaf=model=version=vmaf_v0.6.1:feature=name=psnr:n_subsample=1:shortest=1:"
               "repeatlast=0:n_threads=4:log_fmt=json:log_path=measurement.json")
    with tempfile.TemporaryDirectory() as work:
        result = subprocess.run([ffmpeg, "-nostdin", "-v", "error", "-xerror", *input_arguments(output, False),
                                 *input_arguments(source, False), "-lavfi", filters, "-an", "-fps_mode", "passthrough",
                                 "-enc_time_base", "filter", "-f", "null", "-"], cwd=work, capture_output=True,
                                check=True, timeout=180)
        require(not result.stderr, result.stderr.decode(errors="replace"))
        report = json.loads((Path(work) / "measurement.json").read_bytes())
    require(len(report["frames"]) == frame_count, "VMAF did not cover the expected number of decoded frames")
    score = report["pooled_metrics"]["vmaf"]["mean"]
    chroma = min(frame["metrics"][plane] for frame in report["frames"] for plane in ("psnr_cb", "psnr_cr"))
    require(score >= 95 and chroma >= 20, "The whole-file VMAF or chroma proof failed")
    return score, chroma


def verify_archive(ffmpeg, ffprobe, source, output, video_start, sequence, movie_clock=1000):
    with tempfile.TemporaryDirectory() as work:
        path = Path(work) / "camera.zip"
        run([ffmpeg, "-v", "error", "-nostdin", "-xerror", "-dump_attachment:t:0", str(path), "-i", str(output),
             "-map", "0:v:0", "-c:v", "copy", "-frames:v", "0", "-f", "null", "-"])
        content = source.read_bytes()
        original_moov = next(atom(kind, body) for kind, body in atoms(content) if kind == b"moov")
        with ZipFile(path) as archive:
            require(archive.read("source-quicktime-moov.movbox") == original_moov, "Original QuickTime moov bytes differ")
            metadata = ElementTree.fromstring(archive.read("source-metadata.xml"))
            reference = metadata.find("./streams/stream[@codec_type='video']")
            require(int(reference.get("start_pts")) * Fraction(reference.get("time_base")) == video_start,
                    "Archived camera data references a different first decoded image")
            presented = packet_xml(ffprobe, source, False)
            raw = packet_xml(ffprobe, source, True)
            require(archive.read("data-tracks.xml") == presented and archive.read("data-tracks-unedited.xml") == raw,
                    "Archived camera packet reports differ")
            starts, count = packets_by_track(presented, video_start, content)
            expected_ms = (72 + sequence % 13 * 7, 250 + sequence % 11 * 12)
            # The edit first rounds to the movie clock, then to the camera track's millisecond clock.
            expected = [((start * movie_clock // 1000) * 1000 + movie_clock // 2) // movie_clock for start in expected_ms]
            require(starts == expected, "Camera data timeline changed")
            require(packets_by_track(raw, Fraction(0), content)[0] == [0, 0], "Camera data clock is not rooted in its track")
            return count, path.stat().st_size


def verify_publication(ffmpeg, ffprobe, source, output, fixture, row, timing=inspect_timing, movie_clock=1000):
    original = probe_json(ffprobe, source, "-show_streams")["streams"]
    converted = probe_json(ffprobe, output, "-show_streams")["streams"]
    source_video = track(original, "video")
    output_video = track(converted, "video")
    source_audio = track(original, "audio")
    output_audio = track(converted, "audio")
    require(source_video["codec_name"] == "h264" and source_video["codec_tag_string"] == "avc1"
            and output_video["codec_name"] == "av1" and output_video["pix_fmt"] == "yuv420p"
            and all(source_video[key] == output_video[key] for key in VIDEO_SIGNAL if key not in {"width", "height"})
            and source_video["sample_aspect_ratio"] == output_video["sample_aspect_ratio"] == "1:1",
            "Video format, pixel aspect ratio or colour signal changed")
    source_data = [stream["codec_tag_string"] for stream in original if stream["codec_type"] == "data"]
    require(len(original) == 4 and source_data == ["mebx", "mebx"] and len(converted) == 3
            and track(converted, "attachment")["tags"]["filename"] == "slimdeo-camera-data.zip",
            "Camera tracks or their output attachment differ")
    require(source_audio["codec_name"] == "aac" and source_audio["profile"] == "LC"
            and output_audio["codec_name"] == "flac" and output_audio["bits_per_raw_sample"] == "24"
            and all(item["channels"] == 1 and item["sample_rate"] == "44100" for item in (source_audio, output_audio)),
            "Expected AAC LC and FLAC 24-bit at mono 44.1 kHz")
    source_geometry(source_video)
    portrait_geometry(output_video)
    frame_count, source_start, output_start, maximum_drift = timing(ffprobe, source, output, source_video, output_video)
    start_a, samples_a = audio_frames(ffprobe, source, source_audio, True)
    start_b, samples_b = audio_frames(ffprobe, output, output_audio, False)
    require(samples_a == samples_b and abs((start_a - source_start) - (start_b - output_start)) <= MAX_DRIFT
            and pcm_digest(ffmpeg, source, samples_a) == pcm_digest(ffmpeg, output),
            "Audio samples or video-relative timing differ")
    full_range = source_video["color_range"] == "pc"
    normal = normalization(full_range)
    source_frames = visible_frames(ffmpeg, source, normal, True)
    require(len(source_frames) == frame_count
            and source_frames == visible_frames(ffmpeg, source, normal + "," + DISPLAY_FILTER, False),
            "The source presentation differs from the qualified crop and quarter turn")
    portrait_frames = visible_frames(ffmpeg, output, normal, False)
    require(len(portrait_frames) == frame_count and portrait_frames == visible_frames(ffmpeg, output, normal, True),
            "The decoder does not show the same portrait without automatic orientation")
    displayed, displayed_chroma = measure_vmaf(ffmpeg, source, output, frame_count, full_range)
    require(output.stat().st_size < source.stat().st_size and Fraction(row["vmaf_full"]) >= 95,
            "Publication requires a strict size gain and an integral VMAF score at target")
    packets, archive_bytes = verify_archive(ffmpeg, ffprobe, source, output, source_start,
                                            int(fixture["metadata_sequence"]), movie_clock)
    print(row["file"], frame_count, samples_a, packets, archive_bytes, f"{float(maximum_drift) * 1000:.6f}",
          f"{displayed:.6f}", f"{displayed_chroma:.6f}", sep="\t", flush=True)


def main(verify=verify_publication, description=__doc__):
    parser = argparse.ArgumentParser(description=description)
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
    print("file\tvideo_frames\taudio_samples_per_channel\tmetadata_packets\tarchive_bytes\tmax_timing_drift_ms"
          "\tvmaf_displayed\tmin_chroma_psnr", flush=True)
    for row in rows:
        fixture = fixtures[row["file"]]
        source = args.corpus / args.group / row["file"]
        output = args.outputs / f"{source.stem}-qualified.mkv"
        require(sha256(source) == row["source_sha256"] == fixture["sha256"] and occupied == row["occupied_sha256"],
                "Protected source or occupied destination differs")
        if row["conversion"] == "PUBLISHED":
            require(sha256(output) == row["output_sha256"], "Published output digest differs")
            if fixture["variant"] != "without-display":
                verify(args.ffmpeg, args.ffprobe, source, output, fixture, row)
        else:
            require(not output.exists(), "A rejected candidate produced an output")


if __name__ == "__main__":
    main()
