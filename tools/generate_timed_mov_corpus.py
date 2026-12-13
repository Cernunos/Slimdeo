#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Generate separate development and reserve sets of H.264/AAC QuickTime fixtures.

The base MOV is created with an FFmpeg build that includes libx264 and AAC.
The instrumented tracks use the QuickTime timed metadata sample description,
key table and boxed sample format, with independent edit lists and media data.
"""

import argparse
import csv
import hashlib
import subprocess
from dataclasses import dataclass
from pathlib import Path
from struct import pack, unpack_from


@dataclass(frozen=True)
class Clip:
    width: int
    height: int
    cadence: int
    seconds: str
    pattern: str
    effect: str = ""
    full: bool = True


DEVELOPMENT = [
    Clip(320, 180, 25, "1.60", "testsrc2"),
    Clip(480, 270, 30, "2.40", "testsrc", "hflip", False),
    Clip(640, 480, 24, "2.25", "testsrc2", "hue=h=25"),
]

RESERVE = [
    Clip(320, 240, 24, "2.00", "testsrc2", "vflip"),
    Clip(360, 640, 30, "1.80", "testsrc2", "hue=h=65"),
    Clip(480, 270, 25, "2.60", "testsrc", "vflip", False),
    Clip(640, 360, 30, "2.10", "testsrc2", "hue=h=125"),
    Clip(640, 480, 25, "3.20", "testsrc2", "hflip"),
    Clip(720, 480, 24, "2.75", "testsrc2", "hue=h=195", False),
    Clip(800, 450, 25, "1.68", "testsrc2", "vflip,hflip"),
    Clip(960, 540, 30, "2.50", "testsrc", "hflip"),
    Clip(960, 720, 25, "2.80", "testsrc2", "hue=h=275"),
    Clip(1080, 608, 24, "3.00", "testsrc2", "hue=h=305", False),
    Clip(1280, 720, 25, "2.00", "testsrc2", "vflip"),
    Clip(1440, 1080, 30, "1.50", "testsrc2", "hue=h=45"),
    Clip(720, 540, 25, "3.40", "testsrc2", "noise=alls=4:allf=t+u:all_seed=731"),
    Clip(384, 288, 30, "2.20", "smptebars", "noise=alls=4:allf=t+u:all_seed=946"),
]


def uint(*values):
    return pack(f">{len(values)}I", *values)


def atom(kind, *content):
    body = b"".join(content)
    return uint(8 + len(body)) + kind + body


def atoms(data):
    offset = 0
    while offset < len(data):
        size, kind = unpack_from(">I4s", data, offset)
        if size < 8 or offset + size > len(data):
            raise ValueError(f"Unsupported fixture atom {kind!r} of size {size} at {offset}")
        yield kind, data[offset + 8:offset + size]
        offset += size


def metadata_track(track_id, video_id, movie_timescale, start_ms, sample_duration_ms, chunk_offset, motif, sequence):
    matrix = uint(65536, 0, 0, 0, 65536, 0, 0, 0, 1 << 30)
    key_id = uint(1)
    namespace = b"mdta"
    definition = atom(key_id, atom(b"keyd", namespace, b"org.slimdeo.fixture." + motif),
                      atom(b"dtyp", uint(0, 1)))  # UTF-8 data, Apple standardized datatype namespace.
    samples = [atom(key_id, motif + f"-{sequence}-{index}".encode("ascii")) for index in range(3)]
    duration_ms = len(samples) * sample_duration_ms
    start = start_ms * movie_timescale // 1000
    duration = duration_ms * movie_timescale // 1000
    header = atom(b"tkhd", uint(3, 0, 0, track_id, 0, start + duration, 0, 0), b"\0" * 8,
                  matrix, uint(0, 0))
    edits = atom(b"edts", atom(b"elst", uint(0, 2, start, 0xffffffff, 65536, duration, 0, 65536)))
    reference = atom(b"tref", atom(b"cdsc", uint(video_id)))
    media_header = atom(b"mdhd", uint(0, 0, 0, 1000, duration_ms), b"\0" * 4)
    handler = atom(b"hdlr", uint(0), b"mhlrmeta", uint(0, 0, 0), b"\x08Metadata")
    generic_header = atom(b"gmhd", atom(b"gmin", uint(0), pack(">6H", 0x40, 32768, 32768, 32768, 0, 0)))
    locator = atom(b"dinf", atom(b"dref", uint(0, 1), atom(b"alis", uint(1))))
    sample_description = atom(b"stsd", uint(0, 1), atom(b"mebx", b"\0" * 6, pack(">H", 1), atom(b"keys", definition)))
    sample_table = atom(b"stbl", sample_description,
                        atom(b"stts", uint(0, 1, len(samples), sample_duration_ms)),
                        atom(b"stsc", uint(0, 1, 1, len(samples), 1)),
                        atom(b"stsz", uint(0, 0, len(samples), *(len(sample) for sample in samples))),
                        atom(b"stco", uint(0, 1, chunk_offset)))
    media_info = atom(b"minf", generic_header, locator, sample_table)
    return atom(b"trak", header, reference, edits, atom(b"mdia", media_header, handler, media_info)), b"".join(samples)


def append_metadata(source, destination, sequence):
    entries = list(atoms(source.read_bytes()))
    original, movie = entries[:-1], entries[-1]
    if movie[0] != b"moov" or destination.suffix.lower() != ".mov":
        raise ValueError("Expected a trailing moov and a MOV destination")
    movie_entries = list(atoms(movie[1]))
    movie_header = next(value for kind, value in movie_entries if kind == b"mvhd")
    if movie_header[0] != 0:
        raise ValueError("This fixture expects a version 0 mvhd")
    timescale = unpack_from(">I", movie_header, 12)[0]
    next_id = unpack_from(">I", movie_header, len(movie_header) - 4)[0]
    first_track = next(value for kind, value in movie_entries if kind == b"trak")
    video_header = next(value for kind, value in atoms(first_track) if kind == b"tkhd")
    video_id = unpack_from(">I", video_header, 12)[0]
    movie_entries = [(kind, value[:-4] + uint(next_id + 2) if kind == b"mvhd" else value)
                     for kind, value in movie_entries]
    prefix = b"".join(atom(kind, value) for kind, value in original)
    start_shift = sequence % 13
    track_a, data_a = metadata_track(next_id, video_id, timescale, 80 + start_shift * 10, 160,
                                     len(prefix) + 8, b"lighting", sequence)
    track_b, data_b = metadata_track(next_id + 1, video_id, timescale, 240 + start_shift * 20, 200,
                                     len(prefix) + 8 + len(data_a), b"camera-movement", sequence)
    result = prefix + atom(b"mdat", data_a, data_b) + atom(b"moov",
             *(atom(kind, value) for kind, value in movie_entries), track_a, track_b)
    destination.write_bytes(result)


def build_video(ffmpeg, path, clip, frequency):
    colour = ("range=full:color_primaries=smpte432:color_trc=bt709:colorspace=smpte170m" if clip.full
              else "range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709")
    filters = ",".join(filter(None, (clip.effect, "setparams=" + colour)))
    subprocess.run([
        ffmpeg, "-nostdin", "-hide_banner", "-v", "error", "-n", "-filter_threads", "1",
        "-f", "lavfi", "-i", f"{clip.pattern}=size={clip.width}x{clip.height}:rate={clip.cadence}",
        "-f", "lavfi", "-i", f"sine=frequency={frequency}:sample_rate=44100",
        "-t", clip.seconds, "-map", "0:v:0", "-map", "1:a:0", "-vf", filters,
        "-c:v", "libx264", "-threads:v", "2", "-preset", "veryfast", "-profile:v", "high",
        "-crf", "10", "-pix_fmt", "yuv420p", "-c:a", "aac", "-profile:a", "aac_low", "-ac", "1",
        "-b:a", "96k", str(path),
    ], check=True)


def generate(ffmpeg, directory, group, clips, sequence_start):
    group_path = directory / group
    group_path.mkdir()
    for index, clip in enumerate(clips, start=1):
        sequence = sequence_start + index
        name = f"{group}-{index:02}.mov"
        intermediate = directory / f".base-{name}"
        destination = group_path / name
        frequency = 220 + 27 * sequence
        try:
            build_video(ffmpeg, intermediate, clip, frequency)
            append_metadata(intermediate, destination, sequence)
        finally:
            intermediate.unlink(missing_ok=True)
        yield {
            "group": group, "file": name, "width": clip.width, "height": clip.height, "cadence": clip.cadence,
            "seconds_requested": clip.seconds, "source_pattern": clip.pattern, "effect": clip.effect,
            "range": "full" if clip.full else "limited", "audio_hz": frequency, "metadata_sequence": sequence,
            "source_bytes": destination.stat().st_size, "sha256": hashlib.sha256(destination.read_bytes()).hexdigest(),
        }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="new directory for the fixtures and CSV manifest")
    parser.add_argument("--ffmpeg", default="ffmpeg", help="FFmpeg executable with libx264 to generate the fixtures")
    args = parser.parse_args()
    args.directory.mkdir()
    records = [
        *generate(args.ffmpeg, args.directory, "development", DEVELOPMENT, 100),
        *generate(args.ffmpeg, args.directory, "reserve", RESERVE, 0),
    ]
    with (args.directory / "sources.csv").open("w", encoding="utf-8", newline="") as output:
        writer = csv.DictWriter(output, records[0])
        writer.writeheader()
        writer.writerows(records)


if __name__ == "__main__":
    main()
