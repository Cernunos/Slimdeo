#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Check variable presentation intervals, physical orientation, native tracks and camera archives."""

from fractions import Fraction
from functools import partial

from generate_quicktime_vfr_corpus import CLOCK, read_timeline
from verify_pixel_mett_outputs import MAX_DRIFT, probe_json, require
from verify_quicktime_display_outputs import main, verify_publication, video_frames


def presentation_spans(starts, terminal_duration):
    durations = [after - before for before, after in zip(starts, starts[1:])] + [terminal_duration]
    require(len(starts) == len(durations) and all(length > 0 for length in durations), "Invalid presentation span")
    return list(zip(starts, durations))


def inspect_variable_timing(ffprobe, source, output, source_video, output_video):
    raw = read_timeline(source)
    source_frames = video_frames(ffprobe, source, source_video)
    output_frames = video_frames(ffprobe, output, output_video)
    count = len(raw.presentation)
    require(count == len(source_frames) == len(output_frames), "Decoded frame count changed")
    source_start, output_start = source_frames[0][0], output_frames[0][0]
    require(source_start == int(source_video["start_pts"]) * Fraction(source_video["time_base"]),
            "Decoded source origin differs from the edited track origin")
    origin_drift = abs(source_start - output_start)
    require(origin_drift <= MAX_DRIFT, "The Matroska origin drifts from the camera archive's clock")
    starts = [Fraction(ticks, raw.media_clock) for ticks in raw.relative_ticks]
    terminal = Fraction(raw.terminal_ticks, raw.media_clock)
    edit_duration = (starts[-1] + terminal) * raw.movie_clock
    require(raw.edits == ((edit_duration, raw.presentation[0][0], 65536),),
            "The source coordinate from the edit list does not cover the terminal presentation span")
    require(all(actual - source_start == expected for (actual, _), expected in zip(source_frames, starts)),
            "Decoded source timestamps differ from the QuickTime sample tables")

    packets = probe_json(ffprobe, output, "-select_streams", "v:0", "-show_packets", "-show_entries",
                         "packet=pts,duration")["packets"]
    clock = Fraction(output_video["time_base"])
    muxed_spans = sorted(((int(packet["pts"]) - int(output_video["start_pts"])) * clock,
                          int(packet["duration"]) * clock) for packet in packets)
    decoded_spans = [(start - output_start, length) for start, length in output_frames]
    require(len(muxed_spans) == count and muxed_spans == decoded_spans,
            "Matroska presentation packets and decoded frame timestamps/durations differ")
    expected_spans = presentation_spans(starts, terminal)
    actual_intervals = presentation_spans([start for start, _ in decoded_spans], decoded_spans[-1][1])
    spans = zip(expected_spans, decoded_spans, actual_intervals)
    maximum_drift = max(max(abs(expected_start - start), abs(expected_duration - duration),
                            abs(expected_start + expected_duration - start - duration),
                            abs(expected_duration - interval), abs(interval - duration))
                        for (expected_start, expected_duration), (start, duration), (_, interval) in spans)
    require(all(duration > 0 for _, duration in decoded_spans) and maximum_drift <= MAX_DRIFT,
            "Presentation start, duration, display interval, junction or end differs by more than 1 ms")
    return count, source_start, output_start, max(origin_drift, maximum_drift)


if __name__ == "__main__":
    main(partial(verify_publication, timing=inspect_variable_timing, movie_clock=CLOCK), __doc__)
