// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.Arrays;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;

/** Proves the one-to-one relationship between unedited video and timed metadata samples. */
final class QuickTimeSynchronizedMetadata {
    private final long timescale;
    private final long duration;
    private final long[] intervals;

    QuickTimeSynchronizedMetadata(long timescale, long duration, long[] intervals) {
        this.timescale = timescale;
        this.duration = duration;
        this.intervals = intervals.clone();
    }

    void requireVideoTiming(QuickTimeVideoTables video) throws UnsupportedSourceException {
        if (timescale != video.mediaClock() || duration != video.mediaDuration() || !Arrays.equals(intervals, video.durations())) {
            throw unsupported("The MP4 timed metadata is not synchronized to the original video samples.");
        }
    }

    void requireClock(String timeBase) throws UnsupportedSourceException {
        if (!("1/" + timescale).equals(timeBase)) {
            throw unsupported("The reported MP4 timed metadata clock disagrees with the source sample table.");
        }
    }

    void requirePacket(long index, long previousPts, long pts, long dts, long duration)
            throws UnsupportedSourceException {
        if (index >= intervals.length || pts != nextPts(index, previousPts) || dts != pts || duration != intervals[(int) index]) {
            throw unsupported("A reported MP4 timed metadata sample disagrees with the verified video timeline.");
        }
    }

    private long nextPts(long index, long previousPts) {
        return index == 0 ? 0 : previousPts + intervals[(int) index - 1];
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
