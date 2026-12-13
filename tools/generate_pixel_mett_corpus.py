#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Generate synthetic MP4 with the ISO and Android timed metadata declarations.

The MIME labels are observations reported by ExifTool on Pixel media. The payloads
below are synthetic UTF-8 test data, not a model of any proprietary camera payload.
Fixture generation needs an FFmpeg build with libx265 and AAC. Qualification uses
the same separately bundled FFmpeg and ffprobe before and after the change.
"""

import argparse
import csv
import hashlib
import subprocess
from dataclasses import dataclass
from pathlib import Path
from struct import pack, unpack_from


FIRST_MIME = b"application/meta"
SECOND_MIME = b"application/microvideo-image-meta"


@dataclass(frozen=True)
class Clip:
    width: int
    height: int
    cadence: str
    seconds: str
    pattern: str
    effect: str = ""
    crf: int = 9
    audio_bitrate: str = "144k"


DEVELOPMENT = (
    Clip(256, 192, "25", "1.20", "testsrc2"),
    Clip(480, 272, "30000/1001", "2.05", "testsrc2", "hflip"),
    Clip(640, 360, "24", "3.05", "testsrc", "vflip"),
)

RESERVE = (
    Clip(320, 240, "24", "1.40", "testsrc2", "vflip"),
    Clip(360, 640, "30000/1001", "1.85", "testsrc2", "hue=h=65"),
    Clip(480, 272, "25", "2.60", "testsrc", "vflip"),
    Clip(640, 360, "30000/1001", "2.10", "testsrc2", "hue=h=125"),
    Clip(640, 480, "25", "3.20", "testsrc2", "hflip"),
    Clip(720, 480, "24", "2.75", "testsrc2", "hue=h=195"),
    Clip(800, 450, "25", "1.68", "testsrc2", "vflip,hflip"),
    Clip(960, 540, "30000/1001", "2.50", "testsrc", "hflip"),
    Clip(960, 720, "25", "2.80", "testsrc2", "hue=h=275"),
    Clip(1080, 608, "24", "3.00", "testsrc2", "hue=h=305"),
    Clip(1280, 720, "25", "2.00", "testsrc2", "vflip"),
    Clip(1920, 1080, "30000/1001", "1.50", "testsrc2", "hue=h=45"),
    Clip(720, 540, "25", "3.70", "testsrc2", "noise=alls=4:allf=t+u:all_seed=781"),
    Clip(384, 288, "30", "2.15", "smptebars", "noise=alls=4:allf=t+u:all_seed=837"),
)

EDGES = (
    ("unexpected-mime", DEVELOPMENT[0], b"application/other", ("iso",)),
    ("old-android", DEVELOPMENT[0], FIRST_MIME, ("android-old",)),
    ("no-size-gain", Clip(160, 128, "25", "1.60", "color", crf=36, audio_bitrate="16k"), FIRST_MIME,
     ("iso", "android")),
)


def uint(*values):
    return pack(f">{len(values)}I", *values)


def atom(kind, *content):
    payload = b"".join(content)
    return uint(len(payload) + 8) + kind + payload


def atoms(data):
    offset = 0
    while offset < len(data):
        size, kind = unpack_from(">I4s", data, offset)
        if size < 8 or size > len(data) - offset:
            raise ValueError(f"Invalid fixture box {kind!r} of size {size} at {offset}")
        yield kind, data[offset + 8:offset + size]
        offset += size


def sample_entry(mime, layout):
    if layout == "iso":
        return atom(b"mett", b"\0" * 6, pack(">H", 1), b"\0", mime, b"\0")
    if layout == "android":
        return atom(b"mett", mime, b"\0", mime, b"\0")
    if layout == "android-old":
        return atom(b"mett", mime, b"\0")
    raise ValueError(f"Unknown fixture layout {layout}")


def metadata_track(track_id, video_id, movie_timescale, start_ms, durations, chunk_offset, mime, samples, layout,
                   wide_offsets):
    matrix = uint(65536, 0, 0, 0, 65536, 0, 0, 0, 1 << 30)
    start = start_ms * movie_timescale // 1000
    duration_ms = sum(durations)
    duration = duration_ms * movie_timescale // 1000
    header = atom(b"tkhd", uint(3, 0, 0, track_id, 0, start + duration, 0, 0), b"\0" * 8,
                  matrix, uint(0, 0))
    edits = atom(b"edts", atom(b"elst", uint(0, 2, start, 0xFFFFFFFF, 65536, duration, 0, 65536)))
    reference = atom(b"tref", atom(b"cdsc", uint(video_id)))
    media_header = atom(b"mdhd", uint(0, 0, 0, 1000, duration_ms), pack(">HH", 0x55C4, 0))
    handler = atom(b"hdlr", uint(0, 0), b"meta", b"\0" * 12, b"Synthetic timed metadata\0")
    media_null_header = atom(b"nmhd", uint(0))
    locator = atom(b"dinf", atom(b"dref", uint(0, 1), atom(b"url ", uint(1))))
    entry = sample_entry(mime, layout)
    time_entries = b"".join(uint(1, interval) for interval in durations)
    offsets = (atom(b"co64", uint(0, 1), pack(">Q", chunk_offset)) if wide_offsets
               else atom(b"stco", uint(0, 1, chunk_offset)))
    table = atom(b"stbl", atom(b"stsd", uint(0, 1), entry), atom(b"stts", uint(0, len(durations)), time_entries),
                 atom(b"stsc", uint(0, 1, 1, len(samples), 1)),
                 atom(b"stsz", uint(0, 0, len(samples), *(len(sample) for sample in samples))),
                 offsets)
    media_info = atom(b"minf", media_null_header, locator, table)
    return atom(b"trak", header, reference, edits, atom(b"mdia", media_header, handler, media_info))


def track_for_handler(tracks, handler):
    for track in tracks:
        media = next(body for kind, body in atoms(track) if kind == b"mdia")
        description = next(body for kind, body in atoms(media) if kind == b"hdlr")
        if description[8:12] == handler:
            return track
    raise ValueError(f"Expected a {handler!r} track in the base MP4")


def append_metadata(source, destination, sequence, metadata_first, first_mime=FIRST_MIME, layout="iso"):
    entries = list(atoms(source.read_bytes()))
    if entries[-1][0] != b"moov" or destination.suffix.lower() != ".mp4":
        raise ValueError("Expected a trailing moov and an MP4 destination")
    movie_entries = list(atoms(entries[-1][1]))
    movie_header = next(value for kind, value in movie_entries if kind == b"mvhd")
    if movie_header[0] != 0:
        raise ValueError("Expected a version 0 mvhd")
    timescale = unpack_from(">I", movie_header, 12)[0]
    first_id = unpack_from(">I", movie_header, len(movie_header) - 4)[0]
    tracks = [value for kind, value in movie_entries if kind == b"trak"]
    video = track_for_handler(tracks, b"vide")
    audio = track_for_handler(tracks, b"soun")
    video_header = next(body for kind, body in atoms(video) if kind == b"tkhd")
    video_id = unpack_from(">I", video_header, 12)[0]
    prefix = b"".join(atom(kind, b"mp42" + value[4:] if kind == b"ftyp" and layout.startswith("android") else value)
                      for kind, value in entries[:-1])
    starts = (72 + (sequence % 13) * 11, 235 + (sequence % 11) * 14)
    durations = ((140, 180, 240), (130, 192, 263))
    samples_a = tuple(f'{{"fixture":{sequence},"exposure":{index}}}'.encode() for index in range(3))
    samples_b = tuple(f'{{"marker":"R{sequence}-{index}"}}'.encode() for index in range(3))
    data_a = b"".join(samples_a)
    data_b = b"".join(samples_b)
    wide_offsets = layout == "android" and sequence % 3 == 0
    track_a = metadata_track(first_id, video_id, timescale, starts[0], durations[0], len(prefix) + 8,
                             first_mime, samples_a, layout, wide_offsets)
    track_b = metadata_track(first_id + 1, video_id, timescale, starts[1], durations[1], len(prefix) + 8 + len(data_a),
                             SECOND_MIME, samples_b, layout, wide_offsets)
    ordered = [track_a, atom(b"trak", audio), atom(b"trak", video), track_b] if metadata_first else [
        atom(b"trak", video), atom(b"trak", audio), track_a, track_b]
    other = b"".join(atom(kind, value) for kind, value in movie_entries if kind not in (b"trak", b"mvhd"))
    movie = atom(b"moov", atom(b"mvhd", movie_header[:-4], uint(first_id + 2)), *ordered, other)
    destination.write_bytes(prefix + atom(b"mdat", data_a, data_b) + movie)
    return starts


def build_video(ffmpeg, path, clip, frequency):
    filters = ",".join(filter(None, (clip.effect, "scale=in_range=tv:out_range=pc", "format=yuv420p")))
    subprocess.run([
        ffmpeg, "-nostdin", "-hide_banner", "-v", "error", "-n", "-filter_threads", "1",
        "-f", "lavfi", "-i", f"{clip.pattern}=size={clip.width}x{clip.height}:rate={clip.cadence}",
        "-f", "lavfi", "-i", f"sine=frequency={frequency}:sample_rate=48000",
        "-t", clip.seconds, "-map", "0:v:0", "-map", "1:a:0", "-vf", filters,
        "-c:v", "libx265", "-preset", "ultrafast", "-crf", str(clip.crf), "-tag:v", "hvc1",
        "-x265-params", "pools=none:frame-threads=1:log-level=error:colorprim=bt709:transfer=bt709:colormatrix=bt709:range=full",
        "-color_range", "pc", "-colorspace", "bt709", "-color_trc", "bt709", "-color_primaries", "bt709",
        "-c:a", "aac", "-profile:a", "aac_low", "-ac", "2", "-b:a", clip.audio_bitrate, str(path),
    ], check=True)


def generate(ffmpeg, directory, group, clips, sequence_start):
    for index, (stem, clip, mime, layouts) in enumerate(clips, start=1):
        sequence = sequence_start + index
        intermediate = directory / f".base-{stem}.mp4"
        frequency = 220 + 27 * sequence
        metadata_first = index % 2 == 0
        try:
            build_video(ffmpeg, intermediate, clip, frequency)
            for layout in layouts:
                group_path = directory / (group if group == "edges" else f"{group}-{layout}")
                group_path.mkdir(exist_ok=True)
                name = f"{stem}-{layout}.mp4"
                destination = group_path / name
                starts = append_metadata(intermediate, destination, sequence, metadata_first, mime, layout)
                yield {
                    "group": group_path.name, "file": name, "layout": layout, "width": clip.width, "height": clip.height,
                    "cadence": clip.cadence, "seconds_requested": clip.seconds, "source_pattern": clip.pattern,
                    "effect": clip.effect, "source_crf": clip.crf, "audio_hz": frequency, "metadata_first": metadata_first,
                    "metadata_co64": layout == "android" and sequence % 3 == 0,
                    "first_mime": mime.decode("ascii"), "second_mime": SECOND_MIME.decode("ascii"),
                    "first_start_ms": starts[0], "second_start_ms": starts[1], "source_bytes": destination.stat().st_size,
                    "sha256": hashlib.sha256(destination.read_bytes()).hexdigest(),
                }
        finally:
            intermediate.unlink(missing_ok=True)


def cases(group, clips):
    return [(f"{group}-{index:02}", clip, FIRST_MIME, ("iso", "android")) for index, clip in enumerate(clips, start=1)]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="new directory for synthetic inputs and the source manifest")
    parser.add_argument("--ffmpeg", default="ffmpeg", help="FFmpeg executable with libx265 and AAC for generation")
    args = parser.parse_args()
    args.directory.mkdir()
    records = [
        *generate(args.ffmpeg, args.directory, "development", cases("development", DEVELOPMENT), 100),
        *generate(args.ffmpeg, args.directory, "reserve", cases("reserve", RESERVE), 0),
        *generate(args.ffmpeg, args.directory, "edges", EDGES, 200),
    ]
    with (args.directory / "sources.csv").open("w", encoding="utf-8", newline="") as output:
        writer = csv.DictWriter(output, records[0])
        writer.writeheader()
        writer.writerows(records)


if __name__ == "__main__":
    main()
