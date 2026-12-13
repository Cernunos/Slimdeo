#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Generate synthetic MOV with the camera display aperture and two boxed metadata tracks."""

import argparse
import csv
import hashlib
import subprocess
from dataclasses import dataclass
from pathlib import Path
from struct import pack, unpack_from

from generate_pixel_mett_corpus import atom, atoms, track_for_handler, uint


WIDTH, HEIGHT = 1440, 1080
APERTURE_WIDTH, APERTURE_HEIGHT = 1308, 980
CLOCKWISE_MATRIX = (0, 65536, 0, -65536, 0, 0, HEIGHT << 16, 0, 1 << 30)
IDENTITY_MATRIX = (65536, 0, 0, 0, 65536, 0, 0, 0, 1 << 30)


@dataclass(frozen=True)
class Clip:
    cadence: int | str
    seconds: str
    pattern: str
    effect: str = ""
    crf: int = 7
    signal: str = "p3-full"


DEVELOPMENT = (
    Clip(15, "1.20", "testsrc2", "hflip"),
    Clip(20, "1.90", "testsrc2", "hue=h=80"),
    Clip(20, "1.60", "testsrc2", "vflip", signal="bt709-limited"),
)

RESERVE = (
    Clip(15, "1.20", "testsrc2", "hue=h=15"),
    Clip(20, "1.45", "testsrc2", "hue=h=57,hflip"),
    Clip(15, "1.60", "testsrc2", "hue=h=105,vflip"),
    Clip(20, "1.70", "testsrc2", "hue=h=195"),
    Clip(15, "1.80", "testsrc2", "hue=h=230,hflip,vflip"),
    Clip(20, "1.95", "testsrc2", "hue=h=295"),
    Clip(15, "2.00", "testsrc2", "hue=h=320,vflip"),
    Clip(20, "2.05", "testsrc2", "hue=h=20"),
    Clip(15, "2.20", "testsrc2", "hue=h=45,hflip"),
    Clip(20, "2.30", "testsrc2", "hue=h=85,vflip"),
    Clip(15, "2.60", "testsrc2", "hue=h=125"),
    Clip(20, "2.75", "testsrc2", "hue=h=185"),
    Clip(15, "3.00", "testsrc2", "noise=alls=3:allf=t+u:all_seed=781"),
    Clip(20, "3.20", "smptebars", "noise=alls=3:allf=t+u:all_seed=537", crf=5),
)

EDGES = (
    ("without-display", DEVELOPMENT[0], "without-display"),
    ("wrong-rotation", DEVELOPMENT[0], "wrong-rotation"),
    ("wrong-aperture", DEVELOPMENT[0], "wrong-aperture"),
    ("without-aperture-description", DEVELOPMENT[0], "without-tapt"),
    ("variable-cadence", Clip(20, "1.80", "testsrc2", "select='not(eq(mod(n,7),2))'"), "vfr"),
    ("no-size-gain", Clip(15, "1.40", "color=c=0x547396", crf=38), "compact"),
)

MARKERS = (
    "drawbox=x=0:y=0:w=66:h=ih:c=magenta:t=fill",
    "drawbox=x=iw-66:y=0:w=66:h=ih:c=cyan:t=fill",
    "drawbox=x=66:y=0:w=iw-132:h=50:c=yellow:t=fill",
    "drawbox=x=66:y=ih-50:w=iw-132:h=50:c=green:t=fill",
    "drawbox=x=96:y=88:w=36:h=25:c=red:t=fill",
    "drawbox=x=iw-198:y=ih-120:w=44:h=35:c=blue:t=fill",
)


def rebuild(entries):
    return b"".join(atom(kind, body) for kind, body in entries)


def replace(data, expected, transform):
    entries = list(atoms(data))
    if sum(kind == expected for kind, _ in entries) != 1:
        raise ValueError(f"Expected a single {expected!r} in the fixture template")
    return rebuild((kind, transform(body) if kind == expected else body) for kind, body in entries)


def boxed_metadata_track(track_id, video_id, movie_timescale, start_ms, interval, chunk_offset, motif, sequence):
    key_id = uint(1)
    definition = atom(key_id, atom(b"keyd", b"mdta", b"org.slimdeo.fixture." + motif),
                      atom(b"dtyp", uint(0, 1)))  # UTF-8 data, Apple standardized datatype namespace.
    samples = [atom(key_id, motif + f"-{sequence}-{index}".encode("ascii")) for index in range(3)]
    duration_ms = interval * len(samples)
    start = start_ms * movie_timescale // 1000
    duration = duration_ms * movie_timescale // 1000
    header = atom(b"tkhd", uint(3, 0, 0, track_id, 0, start + duration, 0, 0), b"\0" * 8,
                  uint(*IDENTITY_MATRIX), uint(0, 0))
    edits = atom(b"edts", atom(b"elst", uint(0, 2, start, 0xFFFFFFFF, 65536, duration, 0, 65536)))
    reference = atom(b"tref", atom(b"cdsc", uint(video_id)))
    media_header = atom(b"mdhd", uint(0, 0, 0, 1000, duration_ms), b"\0" * 4)
    handler = atom(b"hdlr", uint(0), b"mhlrmeta", uint(0, 0, 0), b"\x08Metadata")
    generic_header = atom(b"gmhd", atom(b"gmin", uint(0), pack(">6H", 0x40, 32768, 32768, 32768, 0, 0)))
    locator = atom(b"dinf", atom(b"dref", uint(0, 1), atom(b"alis", uint(1))))
    description = atom(b"stsd", uint(0, 1), atom(b"mebx", b"\0" * 6, pack(">H", 1), atom(b"keys", definition)))
    table = atom(b"stbl", description, atom(b"stts", uint(0, 1, len(samples), interval)),
                 atom(b"stsc", uint(0, 1, 1, len(samples), 1)),
                 atom(b"stsz", uint(0, 0, len(samples), *(len(sample) for sample in samples))),
                 atom(b"stco", uint(0, 1, chunk_offset)))
    return atom(b"trak", header, reference, edits, atom(b"mdia", media_header, handler,
                atom(b"minf", generic_header, locator, table))), b"".join(samples)


def add_aperture(media, width, height):
    aperture = atom(b"clap", pack(">8i", width, 1, height, 1, 0, 1, 0, 1))

    def description(body):
        if body[:8] != uint(0, 1):
            raise ValueError("The fixture base needs one AVC sample description")
        return body[:8] + replace(body[8:], b"avc1", lambda entry: entry + aperture)

    return replace(media, b"minf", lambda info: replace(info, b"stbl",
                   lambda table: replace(table, b"stsd", description)))


def display_track(video, variant):
    if variant == "without-display":
        return video
    width = APERTURE_WIDTH - 2 if variant == "wrong-aperture" else APERTURE_WIDTH
    matrix = CLOCKWISE_MATRIX if variant != "wrong-rotation" else (0, -65536, 0, 65536, 0, 0, 0, WIDTH << 16, 1 << 30)

    def track_header(body):
        if body[0] != 0 or len(body) != 84:
            raise ValueError("The fixture base needs a version 0 video track header")
        return body[:40] + pack(">9i", *matrix) + body[76:]

    video = replace(video, b"tkhd", track_header)
    video = replace(video, b"mdia", lambda media: add_aperture(media, width, APERTURE_HEIGHT))
    if variant != "without-tapt":
        def dimensions(kind, wide, high):
            return atom(kind, uint(0, wide << 16, high << 16))

        video += atom(b"tapt", dimensions(b"clef", width, APERTURE_HEIGHT),
                      dimensions(b"prof", WIDTH, HEIGHT), dimensions(b"enof", WIDTH, HEIGHT))
    return video


def append_display_metadata(source, destination, sequence, variant="nominal"):
    entries = list(atoms(source.read_bytes()))
    if entries[-1][0] != b"moov" or destination.suffix.lower() != ".mov":
        raise ValueError("Expected a trailing moov and a MOV destination")
    inner = list(atoms(entries[-1][1]))
    movie_header = next(body for kind, body in inner if kind == b"mvhd")
    if movie_header[0] != 0:
        raise ValueError("The fixture base needs a version 0 movie header")
    clock = unpack_from(">I", movie_header, 12)[0]
    next_id = unpack_from(">I", movie_header, len(movie_header) - 4)[0]
    video = track_for_handler([body for kind, body in inner if kind == b"trak"], b"vide")
    video_header = next(body for kind, body in atoms(video) if kind == b"tkhd")
    video_id = unpack_from(">I", video_header, 12)[0]
    prefix = rebuild(entries[:-1])
    first, first_data = boxed_metadata_track(next_id, video_id, clock, 72 + sequence % 13 * 7, 135,
                                             len(prefix) + 8, b"fixture-light", sequence)
    second, second_data = boxed_metadata_track(next_id + 1, video_id, clock, 250 + sequence % 11 * 12, 160,
                                               len(prefix) + 8 + len(first_data), b"fixture-motion", sequence)
    updated = [(kind, movie_header[:-4] + uint(next_id + 2) if kind == b"mvhd" else
                display_track(body, variant) if kind == b"trak" and body == video else body) for kind, body in inner]
    destination.write_bytes(prefix + atom(b"mdat", first_data, second_data) + atom(b"moov", rebuild(updated), first, second))


def build_video(ffmpeg, path, clip, frequency, variant="nominal", *, h264_options=(), fps_mode=None):
    full_range = clip.signal == "p3-full"
    filters = [clip.effect] if clip.effect else []
    if variant != "compact":
        filters.extend(MARKERS)
    if full_range:
        filters.append("scale=in_range=tv:out_range=pc:in_color_matrix=smpte170m:out_color_matrix=smpte170m")
    filters.extend(("format=yuv420p", "setsar=1"))
    colour = ("pc", "smpte432", "smpte170m") if full_range else ("tv", "bt709", "bt709")
    filters.append(f"setparams=range={colour[0]}:color_primaries={colour[1]}:color_trc=bt709:colorspace={colour[2]}")
    subprocess.run([
        ffmpeg, "-nostdin", "-hide_banner", "-v", "error", "-n", "-filter_threads", "1",
        "-f", "lavfi", "-i", f"{clip.pattern}=size={WIDTH}x{HEIGHT}:rate={clip.cadence}" if "=" not in clip.pattern
        else f"{clip.pattern}:size={WIDTH}x{HEIGHT}:rate={clip.cadence}",
        "-f", "lavfi", "-i", f"sine=frequency={frequency}:sample_rate=44100", "-t", clip.seconds,
        "-map", "0:v:0", "-map", "1:a:0", "-vf", ",".join(filters),
        "-fps_mode", fps_mode or ("vfr" if variant == "vfr" else "cfr"),
        "-c:v", "libx264", "-threads:v", "2", "-preset", "veryfast", "-profile:v", "high", "-crf", str(clip.crf),
        *h264_options,
        "-tag:v", "avc1", "-color_range", colour[0], "-color_primaries", colour[1], "-color_trc", "bt709", "-colorspace", colour[2],
        "-c:a", "aac", "-profile:a", "aac_low", "-ac", "1", "-b:a", "16k" if variant == "compact" else "96k", str(path),
    ], check=True)


def generate(ffmpeg, directory, group, files, start_sequence):
    group_path = directory / group
    group_path.mkdir()
    for index, (stem, clip, variant) in enumerate(files, start=1):
        sequence = start_sequence + index
        name = f"{stem}.mov"
        intermediate = directory / f".base-{name}"
        destination = group_path / name
        frequency = 224 + 17 * sequence
        try:
            build_video(ffmpeg, intermediate, clip, frequency, variant)
            append_display_metadata(intermediate, destination, sequence, variant)
        finally:
            intermediate.unlink(missing_ok=True)
        yield {
            "group": group, "file": name, "variant": variant, "width": WIDTH, "height": HEIGHT, "cadence": clip.cadence,
            "seconds_requested": clip.seconds, "pattern": clip.pattern, "effect": clip.effect, "signal": clip.signal,
            "audio_hz": frequency, "source_crf": clip.crf, "metadata_sequence": sequence,
            "source_bytes": destination.stat().st_size, "sha256": hashlib.sha256(destination.read_bytes()).hexdigest(),
        }


def cases(group, clips):
    return [(f"{group}-{index:02}", clip, "nominal") for index, clip in enumerate(clips, start=1)]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="new directory for synthetic inputs and the source manifest")
    parser.add_argument("--ffmpeg", default="ffmpeg", help="FFmpeg encoder build with libx264 and AAC")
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
