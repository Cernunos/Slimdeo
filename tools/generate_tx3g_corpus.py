#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Generate synthetic MP4 with genuine FFmpeg tx3g subtitle descriptions and timed samples.

Generation uses an FFmpeg build with H.264, AAC and mov_text encoders. Qualification
then uses Slimdeo's bundled FFmpeg and ffprobe. The corpus contains no film footage.
"""

import argparse
import csv
import hashlib
import json
import subprocess
from dataclasses import dataclass
from decimal import Decimal
from pathlib import Path


@dataclass(frozen=True)
class Clip:
    width: int
    height: int
    cadence: str
    seconds: str
    pattern: str
    effect: str = ""
    signal: str = "limited"
    crf: int = 9
    audio_bitrate: str = "160k"


DEVELOPMENT = (
    Clip(256, 192, "25", "1.20", "testsrc2"),
    Clip(480, 272, "30000/1001", "2.05", "testsrc2", "hflip", "full"),
    Clip(640, 360, "24", "3.05", "testsrc2", "vflip", "unspecified"),
)

RESERVE = (
    Clip(320, 192, "24", "1.40", "testsrc2", "vflip"),
    Clip(360, 640, "30000/1001", "1.85", "testsrc2", "hue=h=65"),
    Clip(480, 272, "25", "2.60", "testsrc2", "hue=h=105", "full"),
    Clip(640, 360, "30000/1001", "2.10", "testsrc2", "hue=h=125"),
    Clip(640, 480, "25", "3.20", "testsrc2", "hflip", "unspecified"),
    Clip(720, 480, "24", "2.75", "testsrc2", "hue=h=195", "full"),
    Clip(800, 450, "25", "1.68", "testsrc2", "vflip,hflip"),
    Clip(960, 540, "30000/1001", "2.50", "testsrc", "hflip"),
    Clip(960, 720, "25", "2.80", "testsrc2", "hue=h=275"),
    Clip(1080, 608, "24", "3.00", "testsrc2", "hue=h=305", "unspecified"),
    Clip(1280, 720, "25", "2.00", "testsrc2", "vflip", "full"),
    Clip(1920, 1080, "30000/1001", "1.50", "testsrc2", "hue=h=45"),
    Clip(720, 540, "25", "3.70", "testsrc2", "noise=alls=4:allf=t+u:all_seed=781"),
    Clip(384, 288, "30", "2.15", "smptebars", "noise=alls=4:allf=t+u:all_seed=837"),
    Clip(640, 360, "24000/1001", "4.10", "testsrc2", "hue=h=245"),
    Clip(854, 480, "30", "2.96", "testsrc2", "vflip,hue=h=35", "full"),
)

EDGES = (
    ("style-bold", DEVELOPMENT[0], "styled"),
    ("two-subtitle-tracks", DEVELOPMENT[0], "duplicate"),
    ("no-size-gain", Clip(160, 128, "25", "1.60", "color", crf=36, audio_bitrate="16k"), "plain"),
)

LANGUAGES = ("fra", "eng", "spa", "ita", "por", "und")
TEXT = (
    "Départ en été, déjà prêt",
    "¿Dónde quedó la señal?\nDeuxième ligne",
    "Détail à l’écran · scène n° 3",
    "Lumière, cœur & Café\u0301",
    "À suivre… puis fin",
)


def timestamp(milliseconds):
    seconds, milliseconds = divmod(milliseconds, 1000)
    minutes, seconds = divmod(seconds, 60)
    hours, minutes = divmod(minutes, 60)
    return f"{hours:02}:{minutes:02}:{seconds:02},{milliseconds:03}"


def subtitle_cues(clip, sequence, style):
    duration = int(Decimal(clip.seconds) * 1000)
    start_shift = sequence % 17
    spans = ((7, 21), (26, 42), (46, 59), (65, 76), (86, 93))
    cues = []
    for index, (first, last) in enumerate(spans):
        start = duration * first // 100 + start_shift
        end = duration * last // 100
        content = TEXT[(index + sequence) % len(TEXT)] + f" [{sequence}-{index + 1}]"
        if style == "styled" and index == 0:
            content = f"<b>{content}</b>"
        cues.append({"start_ms": start, "end_ms": end, "text": content})
    return cues


def write_srt(path, cues):
    blocks = [f"{index}\n{timestamp(cue['start_ms'])} --> {timestamp(cue['end_ms'])}\n{cue['text']}"
              for index, cue in enumerate(cues, start=1)]
    path.write_text("\n\n".join(blocks) + "\n", encoding="utf-8", newline="\n")


def build_video(ffmpeg, path, subtitle, clip, frequency, language, default, duplicate=False):
    filters = [clip.effect] if clip.effect else []
    if clip.signal == "full":
        filters.append("scale=in_range=tv:out_range=pc")
    filters.append("format=yuv420p")
    colour = ([] if clip.signal == "unspecified" else
              ["-color_range", "pc" if clip.signal == "full" else "tv", "-colorspace", "bt709",
               "-color_trc", "bt709", "-color_primaries", "bt709"])
    channels = f"aevalsrc=0.11*sin(2*PI*{frequency}*t)|0.22*sin(2*PI*{frequency + 293}*t):s=48000"
    second_track = ["-map", "2:s:0", "-metadata:s:s:1", "language=deu", "-disposition:s:1", "0"] if duplicate else []
    subprocess.run([
        ffmpeg, "-nostdin", "-hide_banner", "-v", "error", "-n", "-filter_threads", "1",
        "-f", "lavfi", "-i", f"{clip.pattern}=size={clip.width}x{clip.height}:rate={clip.cadence}",
        "-f", "lavfi", "-i", channels, "-i", str(subtitle), "-t", clip.seconds,
        "-map", "0:v:0", "-map", "1:a:0", "-map", "2:s:0", *second_track, "-vf", ",".join(filters),
        "-c:v", "libx264", "-threads:v", "2", "-preset", "veryfast", "-profile:v", "high", "-crf", str(clip.crf),
        "-tag:v", "avc1", *colour, "-c:a", "aac", "-profile:a", "aac_low", "-ac", "2", "-b:a", clip.audio_bitrate,
        "-c:s", "mov_text", "-metadata:s:s:0", f"language={language}", "-disposition:s:0", "default" if default else "0",
        str(path),
    ], check=True)


def generate(ffmpeg, directory, group, clips, sequence_start):
    group_path = directory / group
    group_path.mkdir()
    for index, (stem, clip, style) in enumerate(clips, start=1):
        sequence = sequence_start + index
        name = f"{stem}.mp4"
        subtitle = directory / f".stimulus-{stem}.srt"
        destination = group_path / name
        frequency = 220 + 27 * sequence
        language = LANGUAGES[(index - 1) % len(LANGUAGES)]
        default = index % 2 == 0
        cues = subtitle_cues(clip, sequence, style)
        try:
            write_srt(subtitle, cues)
            build_video(ffmpeg, destination, subtitle, clip, frequency, language, default, style == "duplicate")
        finally:
            subtitle.unlink(missing_ok=True)
        yield {
            "group": group, "file": name, "width": clip.width, "height": clip.height, "cadence": clip.cadence,
            "seconds_requested": clip.seconds, "source_pattern": clip.pattern, "effect": clip.effect,
            "signal": clip.signal, "source_crf": clip.crf, "left_hz": frequency, "right_hz": frequency + 293,
            "language": language, "requested_default_subtitle": default, "style": style,
            "source_bytes": destination.stat().st_size, "sha256": hashlib.sha256(destination.read_bytes()).hexdigest(),
            "cues_json": json.dumps(cues, ensure_ascii=False, separators=(",", ":")),
        }


def cases(group, clips):
    return [(f"{group}-{index:02}", clip, "plain") for index, clip in enumerate(clips, start=1)]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="new directory for synthetic inputs and the source manifest")
    parser.add_argument("--ffmpeg", default="ffmpeg", help="FFmpeg encoder build with libx264, AAC and mov_text")
    args = parser.parse_args()
    args.directory.mkdir()
    records = [
        *generate(args.ffmpeg, args.directory, "development", cases("development", DEVELOPMENT), 100),
        *generate(args.ffmpeg, args.directory, "reserve", cases("reserve", RESERVE), 0),
        *generate(args.ffmpeg, args.directory, "edges", EDGES, 200),
    ]
    with (args.directory / "sources.csv").open("w", encoding="utf-8", newline="") as manifest:
        writer = csv.DictWriter(manifest, records[0])
        writer.writeheader()
        writer.writerows(records)


if __name__ == "__main__":
    main()
