// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.Arrays;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;

/** Proves how the source timed metadata samples cover the unedited video. */
final class QuickTimeSynchronizedMetadata {
    private static final long PIXEL_MOVIE_CLOCK = 10_000;
    private static final long PIXEL_CLOCK_RATIO = QuickTimeVideoTables.PORTRAIT_MP4_CLOCK / PIXEL_MOVIE_CLOCK;
    private static final long PIXEL_INITIAL_VIDEO_INTERVAL = 1_500;

    private final long timescale;
    private final long duration;
    private final long[] intervals;
    private final Optional<QuickTimeTimedMetadata.Edit> edit;

    QuickTimeSynchronizedMetadata(long timescale, long duration, long[] intervals,
                                  Optional<QuickTimeTimedMetadata.Edit> edit) {
        this.timescale = timescale;
        this.duration = duration;
        this.intervals = intervals.clone();
        this.edit = edit;
    }

    void requireVideoTiming(QuickTimeVideoTables video) throws UnsupportedSourceException {
        boolean matches = edit.isPresent() ? matchesVideoSuffix(video, edit.orElseThrow())
                : duration == video.mediaDuration() && Arrays.equals(intervals, video.durations());
        if (timescale != video.mediaClock() || !matches) {
            throw unsupported("The MP4 timed metadata is not synchronized to the original video samples.");
        }
    }

    private boolean matchesVideoSuffix(QuickTimeVideoTables video, QuickTimeTimedMetadata.Edit edit) {
        long[] videoIntervals = video.durations();
        return video.movieClock() == PIXEL_MOVIE_CLOCK && timescale == QuickTimeVideoTables.PORTRAIT_MP4_CLOCK
                && videoIntervals.length == intervals.length + 1 && videoIntervals[0] == PIXEL_INITIAL_VIDEO_INTERVAL
                && video.mediaDuration() == duration + videoIntervals[0] && edit.mediaStart() == 0
                && edit.leadingDuration() == nearestMovieTick(videoIntervals[0])
                && edit.mediaDuration() == nearestMovieTick(duration)
                && Arrays.equals(intervals, 0, intervals.length, videoIntervals, 1, videoIntervals.length);
    }

    private static long nearestMovieTick(long mediaTicks) {
        return (mediaTicks + PIXEL_CLOCK_RATIO / 2) / PIXEL_CLOCK_RATIO;
    }

    void requireClock(String timeBase) throws UnsupportedSourceException {
        if (!("1/" + timescale).equals(timeBase)) {
            throw unsupported("The reported MP4 timed metadata clock disagrees with the source sample table.");
        }
    }

    void requirePacket(long index, long previousPts, long pts, long dts, long duration, boolean presented)
            throws UnsupportedSourceException {
        if (index >= intervals.length || pts != nextPts(index, previousPts, presented)
                || dts != pts || duration != intervals[(int) index]) {
            throw unsupported("A reported MP4 timed metadata sample disagrees with the verified video timeline.");
        }
    }

    private long nextPts(long index, long previousPts, boolean presented) {
        if (index == 0) {
            return presented ? edit.map(value -> value.leadingDuration() * PIXEL_CLOCK_RATIO).orElse(0L) : 0;
        }
        return previousPts + intervals[(int) index - 1];
    }

    static UnsupportedSourceException unsupported(String message) {
        return new UnsupportedSourceException(Reason.METT_SAMPLE_TIMELINE, message);
    }

    static UnsupportedSourceException unsupported(Exception cause) {
        var failure = unsupported(cause.getMessage());
        failure.initCause(cause);
        return failure;
    }
}
