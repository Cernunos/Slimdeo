// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.List;
import java.util.Optional;
import java.util.function.IntToLongFunction;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.infrastructure.ffmpeg.QuickTimeVideoTimeline.Frame;

/** Proves a 30000/1001 cadence quantized on the 600 Hz QuickTime clock. */
final class QuickTimeFractionalCadence {
    static final int CLOCK = 600;
    static final int SHORT_INTERVAL = 20;
    static final int LONG_INTERVAL = 21;
    private static final long PHASE_UNITS_PER_TICK = 100;
    private static final long HALF_TICK = PHASE_UNITS_PER_TICK / 2;
    private static final long PERIOD = 2002; // 1001/30000 seconds is exactly 20.02 ticks.

    private QuickTimeFractionalCadence() { }

    record Phase(long earliest, long latest) { }

    static Optional<Phase> decodePhase(long[] durations) throws InterruptedException {
        return phase(durations.length, index -> durations[index], new Phase(-HALF_TICK, HALF_TICK));
    }

    static void requirePresentation(Phase decode, List<Frame> presentation)
            throws UnsupportedSourceException, InterruptedException {
        if (phase(presentation.size(), index -> presentation.get(index).duration(), decode).isEmpty()) {
            throw new UnsupportedSourceException(Reason.UNSUPPORTED_FRAME_TIMING,
                    "The QuickTime decode and presentation times do not share a single rounding phase for 30000/1001 fps.");
        }
    }

    private static Optional<Phase> phase(int frameCount, IntToLongFunction duration, Phase initial)
            throws InterruptedException {
        long earliestPhase = initial.earliest();
        long latestPhase = initial.latest();
        long ticks = 0;
        int longIntervals = 0;
        for (int index = 0; index < frameCount; index++) {
            QuickTimeVideoTables.checkCancelled();
            long interval = duration.applyAsLong(index);
            if (interval < SHORT_INTERVAL || interval > LONG_INTERVAL) {
                return Optional.empty();
            }
            if (interval == LONG_INTERVAL) {
                longIntervals++;
            }
            ticks += interval;
            long residual = ticks * PHASE_UNITS_PER_TICK - (index + 1) * PERIOD;
            // Ties round to even ticks. The exact bounds are even in these units, so moving an
            // excluded bound inward by one unit preserves every nonempty intersection.
            long excludeTie = ticks & 1;
            earliestPhase = Math.max(earliestPhase, residual - HALF_TICK + excludeTie);
            latestPhase = Math.min(latestPhase, residual + HALF_TICK - excludeTie);
        }
        if (longIntervals < 2 || longIntervals == frameCount || earliestPhase > latestPhase) {
            return Optional.empty();
        }
        return Optional.of(new Phase(earliestPhase, latestPhase));
    }
}
