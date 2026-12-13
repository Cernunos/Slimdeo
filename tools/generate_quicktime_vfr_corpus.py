#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Generate synthetic VFR QuickTime MOV with the qualified display and camera tracks."""

import argparse
import csv
import hashlib
from dataclasses import dataclass
from decimal import Decimal
from itertools import accumulate
from pathlib import Path
from struct import pack, unpack_from

from generate_pixel_mett_corpus import atom, atoms, track_for_handler, uint
from generate_quicktime_display_corpus import Clip, append_display_metadata, build_video, rebuild, replace


CLOCK = 600


@dataclass(frozen=True)
class Film:
    cadence: int
    frames: int
    drop_period: int
    drop_phase: int
    composition: str
    style: str = ""
    pattern: str = "testsrc2"
    crf: int = 7


DEVELOPMENT = (
    Film(20, 32, 7, 2, "none", "hflip"),
    Film(25, 45, 5, 3, "unsigned", "hue=h=80"),
    Film(20, 42, 6, 1, "apple", "vflip"),
)

RESERVE = (
    Film(20, 28, 4, 2, "none", "hue=h=18"),
    Film(25, 35, 5, 3, "none", "hue=h=55,hflip"),
    Film(20, 29, 6, 1, "none", "hue=h=91,vflip"),
    Film(25, 43, 7, 4, "none", "hue=h=133"),
    Film(20, 38, 6, 5, "none", "hue=h=214,hflip,vflip"),
    Film(25, 51, 5, 4, "none", "hue=h=248"),
    Film(20, 44, 8, 3, "none", "hue=h=279,vflip"),
    Film(25, 56, 4, 1, "none", "hue=h=304"),
    Film(20, 43, 7, 2, "unsigned", "hue=h=329,hflip"),
    Film(25, 57, 8, 3, "iso-signed", "hue=h=372,vflip"),
    Film(20, 49, 5, 1, "apple", "hue=h=47"),
    Film(25, 66, 6, 2, "apple", "hue=h=69"),
    Film(20, 57, 9, 8, "apple", "noise=alls=3:allf=t+u:all_seed=781"),
    Film(25, 80, 7, 4, "apple", "noise=alls=3:allf=t+u:all_seed=537", "smptebars", crf=5),
)

EDGES = (
    ("cfr-control", Film(20, 32, 0, 0, "none", "hflip"), "cfr-control"),
    ("no-size-gain", Film(20, 32, 7, 2, "none", pattern="color=c=0x547396", crf=38), "compact"),
    ("shortened-edit", DEVELOPMENT[0], "shortened-edit"),
    ("inconsistent-cslg", DEVELOPMENT[2], "inconsistent-cslg"),
)

LONG = Film(20, 244, 4, 2, "apple", "hue=h=202", crf=16)


@dataclass(frozen=True)
class Timeline:
    movie_clock: int
    media_clock: int
    media_duration: int
    edits: tuple
    presentation: tuple
    offsets: tuple
    ctts_version: int | None
    cslg: tuple | None

    @property
    def relative_ticks(self):
        origin = self.presentation[0][0]
        return tuple(start - origin for start, _ in self.presentation)

    @property
    def terminal_ticks(self):
        return self.presentation[-1][1]


def expand_runs(box, signed=False):
    count = unpack_from(">I", box, 4)[0]
    entries = [unpack_from(">Ii" if signed else ">II", box, 8 + index * 8) for index in range(count)]
    return tuple(value for run, value in entries for _ in range(run))


def video_boxes(source):
    movie = dict(atoms(source.read_bytes()))[b"moov"]
    video = track_for_handler([body for tag, body in atoms(movie) if tag == b"trak"], b"vide")
    track = dict(atoms(video))
    media = dict(atoms(track[b"mdia"]))
    table = dict(atoms(dict(atoms(media[b"minf"]))[b"stbl"]))
    return dict(atoms(movie)), track, media, table


def read_timeline(source):
    movie, video, media, table = video_boxes(source)
    movie_header, media_header = movie[b"mvhd"], media[b"mdhd"]
    if movie_header[0] != 0 or media_header[0] != 0:
        raise ValueError("The fixture must use version 0 media and movie headers")
    movie_clock = unpack_from(">I", movie_header, 12)[0]
    media_clock, media_duration = unpack_from(">II", media_header, 12)
    timings = expand_runs(table[b"stts"])
    composition = table.get(b"ctts")
    clock = table.get(b"cslg")
    offsets = expand_runs(composition, bool(composition[0] or clock)) if composition else (0,) * len(timings)
    if len(offsets) != len(timings) or any(tick <= 0 for tick in timings):
        raise ValueError("Fixture decode durations and composition offsets must cover exactly the same samples")
    presentation = tuple(sorted((dts + offset, duration) for dts, offset, duration in
                                zip(accumulate((0, *timings)), offsets, timings)))
    edit = dict(atoms(video[b"edts"]))[b"elst"]
    if edit[0] != 0:
        raise ValueError("The fixture must use a version 0 edit list")
    edits = tuple(unpack_from(">IiI", edit, 8 + index * 12) for index in range(unpack_from(">I", edit, 4)[0]))
    clock_summary = unpack_from(">5i", clock, 4) if clock else None
    return Timeline(movie_clock, media_clock, media_duration, edits, presentation, offsets,
                    composition[0] if composition else None, clock_summary)


def edit_video(source, transform):
    top = list(atoms(source.read_bytes()))
    if top[-1][0] != b"moov":
        raise ValueError("Expected a trailing moov for the replacement fixture")
    movie = list(atoms(top[-1][1]))
    video = track_for_handler([body for tag, body in movie if tag == b"trak"], b"vide")
    patched = [(tag, transform(body) if tag == b"trak" and body == video else body) for tag, body in movie]
    source.write_bytes(rebuild(top[:-1] + [(b"moov", rebuild(patched))]))


def install_apple_composition(source, last_tick_adjustment):
    timeline = read_timeline(source)
    if timeline.ctts_version != 1 or min(timeline.offsets) >= 0:
        raise ValueError("Expected a signed FFmpeg composition table")
    least, greatest = min(timeline.offsets), max(timeline.offsets)
    start = timeline.presentation[0][0]
    end = sum(timeline.presentation[-1]) + last_tick_adjustment
    clock = atom(b"cslg", uint(0), pack(">5i", -least, least, greatest, start, end))

    def sample_table(table):
        return replace(table, b"ctts", lambda body: b"\x00" + body[1:]) + clock

    edit_video(source, lambda video: replace(video, b"mdia", lambda media: replace(
        media, b"minf", lambda info: replace(info, b"stbl", sample_table))))


def shorten_edit(source):
    def shorten(body):
        if body[:8] != uint(0, 1):
            raise ValueError("Expected one ordinary movie edit")
        return body[:8] + uint(unpack_from(">I", body, 8)[0] - 1) + body[12:]

    edit_video(source, lambda video: replace(video, b"edts", lambda edits: replace(edits, b"elst", shorten)))


def write_source(ffmpeg, temporary, destination, film, sequence, variant):
    seconds = f"{Decimal(film.frames) / film.cadence:.4f}"
    # Keep several consecutive frames at both ends so the encoder can flush a normal terminal group.
    drop_frames = f"eq(mod(n,{film.drop_period}),{film.drop_phase})" if film.drop_period else "0"
    if variant == "changing-density":
        drop_frames = f"if(lt(n,80),{drop_frames},if(lt(n,160),eq(mod(n,2),1),eq(mod(n,7),3)))"
    drop = f"select='not(between(n,5,{film.frames - 8})*{drop_frames})'"
    effect = ",".join(filter(None, (film.style, drop)))
    mode = "compact" if variant == "compact" else "vfr"
    options = ("-movie_timescale", str(CLOCK), "-video_track_timescale", str(CLOCK),
               "-bf", "0" if film.composition == "none" else "2")
    if film.composition in ("iso-signed", "apple"):
        options += ("-movflags", "+negative_cts_offsets")
    build_video(ffmpeg, temporary, Clip(film.cadence, seconds, film.pattern, effect, film.crf), 224 + 17 * sequence,
                mode, h264_options=options, fps_mode="vfr")
    if film.composition == "apple":
        install_apple_composition(temporary, 1 if variant == "inconsistent-cslg" else 0)
    if variant == "shortened-edit":
        shorten_edit(temporary)
    append_display_metadata(temporary, destination, sequence, mode)
    return seconds


def source_record(group, destination, film, sequence, variant, seconds):
    timeline = read_timeline(destination)
    ticks = timeline.relative_ticks
    intervals = sorted({after - before for before, after in zip(ticks, ticks[1:])})
    if group in ("development", "reserve", "sampling"):
        start = timeline.presentation[0][0]
        end = sum(timeline.presentation[-1])
        if (timeline.movie_clock != CLOCK or timeline.media_clock != CLOCK or len(intervals) < 2
                or timeline.edits != ((end - start, start, 65536),)):
            raise ValueError(f"Fixture has no exact variable presentation and terminal edit: {destination.name}")
    return {
        "group": group, "file": destination.name, "variant": variant, "composition": film.composition,
        "cadence_requested": film.cadence, "seconds_requested": seconds, "pattern": film.pattern, "effect": film.style,
        "source_crf": film.crf, "metadata_sequence": sequence, "frames": len(ticks), "media_clock": timeline.media_clock,
        "interval_ticks": ",".join(map(str, intervals)), "terminal_ticks": timeline.terminal_ticks,
        "source_bytes": destination.stat().st_size, "sha256": hashlib.sha256(destination.read_bytes()).hexdigest(),
    }


def generate(ffmpeg, root, group, films, start):
    directory = root / group
    directory.mkdir()
    for index, (stem, film, variant) in enumerate(films, start=1):
        sequence = start + index
        temporary = root / f".base-{stem}.mov"
        destination = directory / f"{stem}.mov"
        try:
            seconds = write_source(ffmpeg, temporary, destination, film, sequence, variant)
        finally:
            temporary.unlink(missing_ok=True)
        yield source_record(group, destination, film, sequence, variant, seconds)


def cases(group, films):
    return [(f"{group}-{index:02}", film, "nominal") for index, film in enumerate(films, start=1)]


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
        *generate(args.ffmpeg, args.directory, "sampling", [("changing-density", LONG, "changing-density")], 300),
    ]
    with (args.directory / "sources.csv").open("w", encoding="utf-8", newline="") as manifest:
        writer = csv.DictWriter(manifest, records[0])
        writer.writeheader()
        writer.writerows(records)


if __name__ == "__main__":
    main()
