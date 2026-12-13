#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Build separate synthetic AAC-copy qualification splits for MeasureMkvSize."""

import argparse
import csv
import hashlib
import json
import subprocess
import tempfile
from pathlib import Path

from generate_mkv_size_corpus import CALIBRATION, RESERVE, Scene, filtergraph


RATES = (32_000, 44_100, 48_000)
FIXTURES = (CALIBRATION[0], CALIBRATION[4], CALIBRATION[10])
HEADER = ("split", "family", "scene", "source", "sha256", "target_vmaf", "audio_mode",
          "width", "height", "fps", "frames", "seed")


def run(ffmpeg, *arguments):
    subprocess.run([ffmpeg, "-nostdin", "-v", "error", "-n", "-threads", "1",
                    "-filter_threads", "1", "-filter_complex_threads", "1", *arguments],
                   check=True, timeout=90)


def create_video(ffmpeg, scene, seed, destination):
    video = filtergraph(scene, seed) + ",format=yuv420p,setsar=1"
    run(ffmpeg, "-f", "lavfi", "-i", video, "-map", "0:v:0", "-an",
        "-frames:v", str(scene.frames), "-c:v", "libx264", "-threads:v", "1",
        "-preset", "ultrafast", "-qp", "0", "-g", "1",
        "-x264-params", "colorprim=bt709:transfer=bt709:colormatrix=bt709:range=tv:chromaloc=0",
        "-color_range", "tv", "-colorspace", "bt709", "-color_trc", "bt709", "-color_primaries", "bt709",
        "-chroma_sample_location", "left", "-map_metadata", "-1", "-map_chapters", "-1",
        "-fflags", "+bitexact", "-video_track_timescale", "1000", str(destination))


def audio_filter(scene, seed, rate):
    samples = max(1024, (scene.frames * rate // scene.fps // 1024 - 1) * 1024)
    left = 267 + seed % 274
    right = 740 + seed % 197
    return (f"aevalsrc=0.16*sin(2*PI*{left}*t)*(0.55+0.45*sin(2*PI*0.9*t))"
            f"|0.11*sin(2*PI*{right}*t)*(0.75+0.25*cos(2*PI*1.1*t)):s={rate}:c=stereo,"
            f"atrim=end_sample={samples}")


def create_source(ffmpeg, scene, seed, rate, transport, destination):
    with tempfile.TemporaryDirectory() as working:
        video = Path(working) / "video.mp4"
        create_video(ffmpeg, scene, seed, video)
        audio = audio_filter(scene, seed, rate)
        encode_aac = ("-c:a", "aac", "-profile:a", "aac_low", "-flags:a", "+bitexact",
                      "-b:a", str(48_000 + 16_000 * (seed % 5)))
        if transport == "adts":
            adts = Path(working) / "audio.aac"
            run(ffmpeg, "-f", "lavfi", "-i", audio, *encode_aac, "-f", "adts", str(adts))
            audio_input = ("-i", str(adts))
            audio_settings = ("-c:a", "copy", "-bsf:a", "aac_adtstoasc")
        else:
            audio_input = ("-f", "lavfi", "-i", audio)
            audio_settings = encode_aac
        container_settings = ()
        if destination.suffix == ".mp4":
            # ADTS does not convey priming instructions. Keep every packet presented in the MP4.
            container_settings = ("-movflags", "+faststart", "-video_track_timescale", "1000",
                                  "-use_editlist", "0" if transport == "adts" else "1")
        run(ffmpeg, "-i", str(video), *audio_input, "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy",
            *audio_settings, "-map_metadata", "-1", "-map_chapters", "-1", "-fflags", "+bitexact",
            *container_settings, str(destination))


def validate_source(ffprobe, source, scene, rate):
    report = subprocess.run([ffprobe, "-v", "error", "-show_streams", "-show_format", "-of", "json", str(source)],
                            check=True, timeout=20, capture_output=True)
    metadata = json.loads(report.stdout)
    streams = metadata["streams"]
    expected_format = "mp4" if source.suffix == ".mp4" else "matroska"
    if len(streams) != 2 or expected_format not in metadata["format"]["format_name"].split(","):
        raise ValueError(f"Unexpected container or number of streams for {source}")
    expected_video = {"codec_type": "video", "codec_name": "h264", "pix_fmt": "yuv420p",
                      "color_range": "tv", "color_space": "bt709", "color_primaries": "bt709",
                      "color_transfer": "bt709", "width": scene.width, "height": scene.height,
                      "r_frame_rate": f"{scene.fps}/1"}
    expected_audio = {"codec_type": "audio", "codec_name": "aac", "profile": "LC", "sample_rate": str(rate),
                      "channels": 2, "channel_layout": "stereo"}
    for stream, expected in zip(streams, (expected_video, expected_audio)):
        if any(stream.get(field) != value for field, value in expected.items()):
            raise ValueError(f"Unexpected media profile for {source}: {stream}")


def dataset(split, containers):
    if split == "edge":
        for rate in RATES:
            scene = Scene("grille", 160, 96, 25, 60, 2_500 + rate)
            yield f"aac-mp4-natif-{rate}", "grille", scene, scene.seed, rate, "native", ".mp4"
        return
    scenes = FIXTURES if split == "calibration" else RESERVE
    split_seed = 10_000 if split == "calibration" else 60_000
    for container in containers:
        for rate in RATES:
            for index, scene in enumerate(scenes, 1):
                transport = "adts" if container == "mp4" or index % 2 == 0 else "native"
                seed = split_seed + scene.seed + rate + (200_000 if container == "mp4" else 0)
                yield (f"aac-{container}-{rate}", f"{index:02d}-{scene.name}-{transport}",
                       scene, seed, rate, transport, "." + container)


def digest(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("split", choices=("calibration", "reserve", "edge"))
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--ffprobe", default="ffprobe")
    parser.add_argument("--containers", choices=("mkv", "mp4", "both"), default="both",
                        help="Families in calibration and reserve. Edge always tests native MP4.")
    args = parser.parse_args()
    containers = ("mkv", "mp4") if args.containers == "both" else (args.containers,)
    target = args.root / args.split
    target.mkdir(parents=True, exist_ok=False)
    with (target / "sources.tsv").open("x", encoding="utf-8", newline="") as manifest:
        writer = csv.writer(manifest, delimiter="\t", lineterminator="\n")
        writer.writerow(HEADER)
        digests = set()
        for family, label, scene, seed, rate, transport, extension in dataset(args.split, containers):
            source = target / (f"{family}-{label}" + extension)
            create_source(args.ffmpeg, scene, seed, rate, transport, source)
            validate_source(args.ffprobe, source, scene, rate)
            checksum = digest(source)
            if checksum in digests:
                raise ValueError(f"Duplicate media content in {args.split}: {source}")
            digests.add(checksum)
            writer.writerow((args.split, family, label, source.name, checksum, 95, "COPY",
                             scene.width, scene.height, scene.fps, scene.frames, seed))
    print(target / "sources.tsv")


if __name__ == "__main__":
    main()
