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
from itertools import groupby
from pathlib import Path
from struct import iter_unpack, pack, unpack_from


FIRST_MIME = b"application/meta"
SECOND_MIME = b"application/microvideo-image-meta"
MOTION_PHOTO_HIGHRES = b"application/motionphoto-highres"
MICROVIDEO_STREAM = b"application/microvideo-meta-stream"
CLOCKWISE_ROTATION = (0, 65536, 0, -65536, 0, 0, 0, 0, 1 << 30)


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
                   wide_offsets, *, media_timescale=1000, edit=True):
    matrix = uint(65536, 0, 0, 0, 65536, 0, 0, 0, 1 << 30)
    start = start_ms * movie_timescale // 1000
    media_duration = sum(durations)
    duration = media_duration * movie_timescale // media_timescale
    header = atom(b"tkhd", uint(3, 0, 0, track_id, 0, start + duration, 0, 0), b"\0" * 8,
                  matrix, uint(0, 0))
    edits = atom(b"edts", atom(b"elst", uint(0, 2, start, 0xFFFFFFFF, 65536, duration, 0, 65536))) if edit else b""
    reference = atom(b"tref", atom(b"cdsc", uint(video_id))) if video_id is not None else b""
    media_header = atom(b"mdhd", uint(0, 0, 0, media_timescale, media_duration), pack(">HH", 0x55C4, 0))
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


def append_metadata(source, destination, sequence, metadata_first, first_mime=FIRST_MIME, layout="iso", *, portrait=False):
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
    starts = (0, 0) if portrait else (72 + (sequence % 13) * 11, 235 + (sequence % 11) * 14)
    durations = ((3600, 3600, 3690), (0,)) if portrait else ((140, 180, 240), (130, 192, 263))
    timing = dict(media_timescale=90000, edit=False) if portrait else {}
    samples_a = tuple(f'{{"fixture":{sequence},"exposure":{index}}}'.encode() for index in range(3))
    samples_b = tuple(f'{{"marker":"R{sequence}-{index}"}}'.encode() for index in range(len(durations[1])))
    data_a = b"".join(samples_a)
    data_b = b"".join(samples_b)
    wide_offsets = layout == "android" and sequence % 3 == 0
    track_a = metadata_track(first_id, video_id, timescale, starts[0], durations[0], len(prefix) + 8,
                             first_mime, samples_a, layout, wide_offsets, **timing)
    track_b = metadata_track(first_id + 1, video_id, timescale, starts[1], durations[1], len(prefix) + 8 + len(data_a),
                             SECOND_MIME, samples_b, layout, wide_offsets, **timing)
    if portrait:
        video = b"".join(atom(kind, rotate_track_header(body) if kind == b"tkhd" else body) for kind, body in atoms(video))
    ordered = [track_a, atom(b"trak", audio), atom(b"trak", video), track_b] if metadata_first else [
        atom(b"trak", video), atom(b"trak", audio), track_a, track_b]
    other = b"".join(atom(kind, value) for kind, value in movie_entries if kind not in (b"trak", b"mvhd"))
    movie = atom(b"moov", atom(b"mvhd", movie_header[:-4], uint(first_id + 2)), *ordered, other)
    destination.write_bytes(prefix + atom(b"mdat", data_a, data_b) + movie)
    return starts


def rotate_track_header(header):
    if header[0] != 0:
        raise ValueError("Expected a version 0 track header")
    return header[:40] + pack(">9i", *CLOCKWISE_ROTATION) + header[76:]


def sample_durations(clock):
    return [duration for count, duration in iter_unpack(">II", clock[8:]) for _ in range(count)]


def rewrite_sample_durations(data, *, first_gap, terminal_still):
    """Change only the clock tables, which follow the unmodified media bytes in the fixture."""
    entries = dict(atoms(data))
    header = entries[b"mdhd"]
    information = dict(atoms(entries[b"minf"]))
    tables = dict(atoms(information[b"stbl"]))
    clock = tables[b"stts"]
    durations = sample_durations(clock)
    if header[0] != 0 or len(durations) < 2 or not all(durations) or b"ctts" in tables:
        raise ValueError("Expected a version 0 media header and positive frame durations in decode order")
    durations[0] += first_gap
    if terminal_still:
        durations[-1] = 0
    timing_entries = [uint(len(list(run)), duration) for duration, run in groupby(durations)]
    tables[b"stts"] = uint(0, len(timing_entries)) + b"".join(timing_entries)
    information[b"stbl"] = b"".join(atom(kind, body) for kind, body in tables.items())
    entries[b"minf"] = b"".join(atom(kind, body) for kind, body in information.items())
    entries[b"mdhd"] = header[:16] + uint(sum(durations)) + header[20:]
    return b"".join(atom(kind, body) for kind, body in entries.items()), len(durations)


def motion_photo_av_track(track, portrait=False, first_gap=0):
    entries = dict(atoms(track))
    header = entries[b"tkhd"]
    if header[0] != 0 or b"edts" in entries:
        raise ValueError("Expected a version 0 track header without edits")
    if portrait:
        entries[b"tkhd"] = rotate_track_header(header)
    entries[b"mdia"], sample_count = rewrite_sample_durations(entries[b"mdia"], first_gap=first_gap, terminal_still=True)
    return atom(b"trak", *(atom(kind, body) for kind, body in entries.items())), sample_count


def append_motion_photo(source, destination):
    """Build the synthetic three-MIME Pixel Motion Photo layout with punctual and terminal samples."""
    entries = list(atoms(source.read_bytes()))
    if entries[-1][0] != b"moov" or destination.suffix.lower() != ".mp4":
        raise ValueError("Expected an MP4 destination and a source with a trailing moov")
    movie_entries = list(atoms(entries[-1][1]))
    header = next(body for kind, body in movie_entries if kind == b"mvhd")
    movie_timescale = unpack_from(">I", header, 12)[0]
    next_id = unpack_from(">I", header, len(header) - 4)[0]
    tracks = [value for kind, value in movie_entries if kind == b"trak"]
    video = track_for_handler(tracks, b"vide")
    video_header = next(body for kind, body in atoms(video) if kind == b"tkhd")
    video_id = unpack_from(">I", video_header, 12)[0]
    video_track, frame_count = motion_photo_av_track(video, portrait=True)
    audio_track, _ = motion_photo_av_track(track_for_handler(tracks, b"soun"), first_gap=6144)
    prefix = b"".join(atom(kind, b"mp42" + body[4:] if kind == b"ftyp" else body) for kind, body in entries[:-1])
    descriptors = (
        (MOTION_PHOTO_HIGHRES, (72000, 0), (b"fixture:highres", b"fixture:last-highres")),
        (MICROVIDEO_STREAM, (3600,) * (frame_count - 1) + (0,), tuple(f"fixture:stream-{frame}".encode("ascii")
                                                                      for frame in range(frame_count))),
        (SECOND_MIME, (0,), (b"fixture:image",)),
    )
    payload = bytearray()
    metadata = []
    for mime, durations, samples in descriptors:
        metadata.append(metadata_track(next_id + len(metadata), video_id, movie_timescale, 0, durations,
                                       len(prefix) + 8 + len(payload), mime, samples, "android", False,
                                       media_timescale=90000, edit=False))
        payload.extend(b"".join(samples))
    other = b"".join(atom(kind, body) for kind, body in movie_entries if kind not in (b"trak", b"mvhd"))
    movie = atom(b"moov", atom(b"mvhd", header[:-4], uint(next_id + len(metadata))),
                 video_track, metadata[0], audio_track, *metadata[1:], other)
    destination.write_bytes(prefix + atom(b"mdat", payload) + movie)


def slow_motion_audio(track, movie_timescale):
    entries = dict(atoms(track))
    header = entries[b"tkhd"]
    if header[0] != 0 or b"edts" in entries:
        raise ValueError("Expected a version 0 audio track header without edits")
    # Keep the presentation gap after the first AAC packet, with no silent samples inserted.
    entries[b"mdia"], _ = rewrite_sample_durations(entries[b"mdia"], first_gap=312, terminal_still=False)
    clock = dict(atoms(entries[b"mdia"]))[b"mdhd"]
    timescale, duration = unpack_from(">II", clock, 12)
    movie_duration = (duration * movie_timescale + timescale - 1) // timescale
    entries[b"tkhd"] = header[:20] + uint(movie_duration) + header[24:]
    return atom(b"trak", *(atom(kind, body) for kind, body in entries.items()))


def append_slow_motion(source, destination, *, missing_terminal=False, leading_edit=False):
    """Add opaque synthetic metadata aligned to the video or its edited suffix."""
    entries = list(atoms(source.read_bytes()))
    if entries[-1][0] != b"moov" or destination.suffix.lower() != ".mp4":
        raise ValueError("Expected an MP4 destination and a source with a trailing moov")
    movie_entries = list(atoms(entries[-1][1]))
    header = next(body for kind, body in movie_entries if kind == b"mvhd")
    movie_timescale = unpack_from(">I", header, 12)[0]
    next_id = unpack_from(">I", header, len(header) - 4)[0]
    tracks = [value for kind, value in movie_entries if kind == b"trak"]
    video = dict(atoms(track_for_handler(tracks, b"vide")))
    audio = slow_motion_audio(track_for_handler(tracks, b"soun"), movie_timescale)
    media = dict(atoms(video[b"mdia"]))
    timescale, = unpack_from(">I", media[b"mdhd"], 12)
    tables = dict(atoms(dict(atoms(media[b"minf"]))[b"stbl"]))
    durations = sample_durations(tables[b"stts"])
    if b"edts" in video or b"ctts" in tables or not durations or not all(durations):
        raise ValueError("The fixture video must use positive sample durations without edits or composition offsets")
    if missing_terminal:
        durations.pop()
    if leading_edit:
        if missing_terminal or movie_timescale != 10000 or timescale != 90000 or durations[0] != 1500:
            raise ValueError("A leading edit fixture requires a 1500-tick first frame and a 10000-tick movie clock")
        durations.pop(0)
    packets = tuple(f"fixture:sample:{index:03}".encode("ascii") for index in range(len(durations)))
    prefix = b"".join(atom(kind, b"mp42" + body[4:] if kind == b"ftyp" else body) for kind, body in entries[:-1])
    metadata = metadata_track(next_id, None, movie_timescale, 0, durations, len(prefix) + 8, FIRST_MIME,
                              packets, "android", True, media_timescale=timescale, edit=False)
    if leading_edit:
        _, track_body = next(atoms(metadata))
        track = dict(atoms(track_body))
        duration = (sum(durations) + 4) // 9
        track[b"edts"] = atom(b"elst", uint(1 << 24, 2), pack(">QqiQqi", 167, -1, 65536, duration, 0, 65536))
        track[b"tkhd"] = track[b"tkhd"][:20] + uint(duration) + track[b"tkhd"][24:]
        metadata = atom(b"trak", *(atom(kind, body) for kind, body in track.items()))
    video[b"tkhd"] = rotate_track_header(video[b"tkhd"])
    video_track = atom(b"trak", *(atom(kind, body) for kind, body in video.items()))
    other = b"".join(atom(kind, body) for kind, body in movie_entries if kind not in (b"trak", b"mvhd"))
    movie = atom(b"moov", atom(b"mvhd", header[:-4], uint(next_id + 1)), metadata, audio, video_track, other)
    destination.write_bytes(prefix + atom(b"mdat", *packets) + movie)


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
