#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Freeze separate synthetic QuickTime samples at 30000/1001 fps on a 600 Hz clock."""

import argparse
import csv
import hashlib
from dataclasses import dataclass
from decimal import Decimal
from fractions import Fraction
from itertools import accumulate, groupby
from pathlib import Path
from struct import pack, unpack_from

from generate_pixel_mett_corpus import atoms, uint
from generate_quicktime_display_corpus import Clip, append_display_metadata, build_video, rebuild, replace
from generate_quicktime_vfr_corpus import CLOCK, edit_video, expand_runs, install_apple_composition, read_timeline, video_boxes


RATE = "30000/1001"
STEP = Fraction(1001, 50)


@dataclass(frozen=True)
class Film:
    frames: int
    phase: int
    composition: str
    effect: str
    pattern: str = "testsrc2"
    signal: str = "p3-full"


# The phase is expressed in hundredths of one media tick. Zero-based long intervals
# at 23 and 72 mirror the phase ties of the reported MOV.
DEVELOPMENT = (
    Film(92, 4, "apple", "hflip"),
    Film(97, -25, "none", "hue=h=80"),
    Film(78, 26, "unsigned", "vflip"),
)

RESERVE = (
    Film(103, -46, "none", "hue=h=18"),
    Film(91, -30, "unsigned", "hue=h=55,hflip"),
    Film(83, -16, "none", "hue=h=91,vflip"),
    Film(82, -4, "signed", "hue=h=133"),
    Film(76, 0, "none", "hue=h=214,hflip,vflip", signal="bt709-limited"),
    Film(94, 4, "apple", "hue=h=248"),
    Film(75, 8, "none", "hue=h=279,vflip"),
    Film(71, 14, "apple", "hue=h=304"),
    Film(66, 24, "unsigned", "hue=h=329,hflip"),
    Film(60, 34, "signed", "hue=h=372,vflip", signal="bt709-limited"),
    Film(55, 40, "none", "noise=alls=3:allf=t+u:all_seed=781"),
    Film(56, 44, "apple", "noise=alls=3:allf=t+u:all_seed=537", "smptebars"),
)


def grid(film):
    # Fraction implements nearest rounding with ties to an even integer.
    return tuple(round(index * STEP + Fraction(film.phase, 100)) for index in range(film.frames + 1))


def sample_runs(values, signed=False):
    entries = [(len(tuple(run)), value) for value, run in groupby(values)]
    return uint((1 << 24) if signed else 0, len(entries)) + b"".join(
        pack(">Ii" if signed else ">II", count, value) for count, value in entries)


def replace_duration(header, offset, duration):
    if header[0] != 0:
        raise ValueError("Expected a version 0 QuickTime duration")
    return header[:offset] + uint(duration) + header[offset + 4:]


def retime(source, points):
    _, _, _, table = video_boxes(source)
    original = read_timeline(source)
    intervals = tuple(after - before for before, after in zip(points, points[1:]))
    shifts = original.offsets
    if len(shifts) != len(intervals):
        raise ValueError("FFmpeg wrote a different number of samples than the frozen fixture")
    before = tuple(accumulate((0, *expand_runs(table[b"stts"]))))[:-1]
    presentation_order = sorted(range(len(shifts)), key=lambda index: before[index] + shifts[index])
    start = original.presentation[0][0]
    offsets = [0] * len(shifts)
    for rank, index in enumerate(presentation_order):
        offsets[index] = start + points[rank] - points[index]

    def samples(body):
        body = replace(body, b"stts", lambda _: sample_runs(intervals))
        if original.ctts_version is not None:
            body = replace(body, b"ctts", lambda _: sample_runs(offsets, original.ctts_version == 1))
        elif any(offsets):
            raise ValueError("A non-reordered fixture unexpectedly requires a composition table")
        return body

    def media(media_box):
        media_box = replace(media_box, b"mdhd", lambda header: replace_duration(header, 16, points[-1]))
        return replace(media_box, b"minf", lambda information: replace(information, b"stbl", samples))

    def track(body):
        body = replace(body, b"mdia", media)
        body = replace(body, b"tkhd", lambda header: replace_duration(header, 20, points[-1]))
        return replace(body, b"edts", lambda edits: replace(
            edits, b"elst", lambda _: uint(0, 1, points[-1], start, 65536)))

    edit_video(source, track)
    # Preserve the larger of the audio/movie duration and the patched video duration.
    entries = list(atoms(source.read_bytes()))
    movie = replace(entries[-1][1], b"mvhd", lambda header:
                    replace_duration(header, 16, max(points[-1], unpack_from(">I", header, 16)[0])))
    source.write_bytes(rebuild(entries[:-1] + [(b"moov", movie)]))


def record(group, final, film, sequence, points):
    timeline = read_timeline(final)
    _, _, _, tables = video_boxes(final)
    intervals = expand_runs(tables[b"stts"])
    longs = [index for index, length in enumerate(intervals) if length == 21]
    start = timeline.presentation[0][0]
    decoded_boundaries = tuple(accumulate((0, *intervals)))
    starts = timeline.relative_ticks
    presented_boundaries = (*starts, starts[-1] + timeline.terminal_ticks)
    if (timeline.movie_clock != CLOCK or timeline.media_clock != CLOCK or set(intervals) != {20, 21}
            or len(longs) < 2 or decoded_boundaries != points or presented_boundaries != points
            or timeline.edits != ((points[-1], start, 65536),)):
        raise ValueError(f"{final.name} does not cover the planned fractional presentation")
    return {
        "group": group, "file": final.name, "variant": "fractional", "composition": film.composition,
        "frame_rate": RATE, "phase_hundredths_tick": film.phase, "pattern": film.pattern, "effect": film.effect,
        "signal": film.signal, "metadata_sequence": sequence, "frames": film.frames, "media_clock": CLOCK,
        "interval_ticks": "20,21", "long_decode_intervals": ",".join(map(str, longs)),
        "terminal_ticks": timeline.terminal_ticks, "source_bytes": final.stat().st_size,
        "sha256": hashlib.sha256(final.read_bytes()).hexdigest(),
    }


def generate(ffmpeg, root, group, films, start):
    directory = root / group
    directory.mkdir()
    for index, film in enumerate(films, start=1):
        sequence = start + index
        name = f"{group}-{index:02}.mov"
        temporary = root / f".base-{name}"
        final = directory / name
        points = grid(film)
        seconds = f"{Decimal(film.frames) * 1001 / 30000:.6f}"
        options = ("-movie_timescale", str(CLOCK), "-video_track_timescale", str(CLOCK),
                   "-bf", "0" if film.composition == "none" else "2")
        if film.composition in ("signed", "apple"):
            options += ("-movflags", "+negative_cts_offsets")
        try:
            build_video(ffmpeg, temporary, Clip(RATE, seconds, film.pattern, film.effect, signal=film.signal),
                        224 + 17 * sequence, h264_options=options)
            retime(temporary, points)
            if film.composition == "apple":
                install_apple_composition(temporary, 0)
            append_display_metadata(temporary, final, sequence)
        finally:
            temporary.unlink(missing_ok=True)
        yield record(group, final, film, sequence, points)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="new directory for synthetic inputs and the source manifest")
    parser.add_argument("--ffmpeg", default="ffmpeg", help="FFmpeg encoder build with libx264 and AAC")
    args = parser.parse_args()
    args.directory.mkdir()
    records = [
        *generate(args.ffmpeg, args.directory, "development", DEVELOPMENT, 100),
        *generate(args.ffmpeg, args.directory, "reserve", RESERVE, 0),
    ]
    with (args.directory / "sources.csv").open("w", encoding="utf-8", newline="") as manifest:
        writer = csv.DictWriter(manifest, records[0])
        writer.writeheader()
        writer.writerows(records)


if __name__ == "__main__":
    main()
