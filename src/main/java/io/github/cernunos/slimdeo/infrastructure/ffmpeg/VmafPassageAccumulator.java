// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.util.ArrayDeque;
import io.github.cernunos.slimdeo.domain.PassageQuality;

/**
 * Collects the first minimum-mean, frame-aligned window closest to one second and
 * the nearest-rank 5th percentile, rounded down to hundredths of a point. Memory
 * depends on the frame rate and score precision, and stays constant as the clip grows.
 */
final class VmafPassageAccumulator {
    private static final Duration WINDOW_DURATION = Duration.ofSeconds(1);
    private static final long WINDOW_NANOS = WINDOW_DURATION.toNanos();
    private static final int PERCENTILE_DECIMAL_PLACES = 2;
    private static final int SCORE_BUCKETS = 10_001;

    private final Duration framePeriod;
    private final long framesPerWindow;
    private final ArrayDeque<BigDecimal> window = new ArrayDeque<>();
    private final long[] histogram = new long[SCORE_BUCKETS];
    private long frames;
    private long weakestStartFrame;
    private BigDecimal windowSum = BigDecimal.ZERO;
    private BigDecimal weakestWindowSum;

    VmafPassageAccumulator(Duration framePeriod) {
        if (framePeriod.isZero() || framePeriod.isNegative()) {
            throw new IllegalArgumentException("The frame period must be positive");
        }
        this.framePeriod = framePeriod;
        long periodNanos = framePeriod.compareTo(WINDOW_DURATION) < 0 ? framePeriod.toNanos() : WINDOW_NANOS;
        framesPerWindow = (WINDOW_NANOS + periodNanos / 2) / periodNanos;
    }

    void add(BigDecimal score) {
        int bucket = score.movePointRight(PERCENTILE_DECIMAL_PLACES).intValue();
        histogram[bucket]++;
        if (window.size() == framesPerWindow) {
            windowSum = windowSum.subtract(window.removeFirst());
        }
        window.addLast(score);
        windowSum = windowSum.add(score);
        frames++;
        if (window.size() == framesPerWindow
                && (weakestWindowSum == null || windowSum.compareTo(weakestWindowSum) < 0)) {
            weakestStartFrame = frames - framesPerWindow;
            weakestWindowSum = windowSum;
        }
    }

    PassageQuality result() {
        long windowFrames = Math.min(frames, framesPerWindow);
        BigDecimal sum = weakestWindowSum == null ? windowSum : weakestWindowSum;
        BigDecimal mean = sum.divide(BigDecimal.valueOf(windowFrames), MathContext.DECIMAL128);
        return new PassageQuality(percentile5(), mean, framePeriod.multipliedBy(weakestStartFrame),
                framePeriod.multipliedBy(windowFrames), weakestStartFrame, windowFrames);
    }

    private BigDecimal percentile5() {
        long rank = 1 + (frames - 1) / 20;
        long seen = 0;
        for (int bucket = 0; bucket < histogram.length; bucket++) {
            seen += histogram[bucket];
            if (seen >= rank) {
                return BigDecimal.valueOf(bucket, PERCENTILE_DECIMAL_PLACES);
            }
        }
        throw new IllegalStateException("The percentile requires at least one measured frame");
    }
}
