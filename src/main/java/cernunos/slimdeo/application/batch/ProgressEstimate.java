// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.time.Duration;
import java.util.Optional;
import java.util.OptionalDouble;

/** Conservative, local linear estimate from two comparable advancing intervals; never predicts later attempts. */
final class ProgressEstimate {
    private static final long MIN_INTERVAL = Duration.ofMillis(500).toNanos();
    private static final long MIN_SPAN = Duration.ofSeconds(2).toNanos();
    private static final long FRESHNESS = Duration.ofSeconds(2).toNanos();
    private static final long MAX_SECONDS = Duration.ofDays(7).toSeconds();
    private long anchorTime;
    private double anchorFraction;
    private long previousInterval;
    private double previousRate;
    private Optional<Duration> estimate = Optional.empty();
    private boolean anchored;

    void reset() {
        anchored = false;
        previousRate = 0;
        previousInterval = 0;
        estimate = Optional.empty();
    }

    void observe(OptionalDouble fraction, long now) {
        if (fraction.isEmpty() || !(fraction.getAsDouble() >= 0 && fraction.getAsDouble() < 1)) {
            reset();
            return;
        }
        double value = fraction.getAsDouble();
        if (!anchored || value < anchorFraction) {
            reset();
            anchored = true;
            anchorFraction = value;
            anchorTime = now;
            return;
        }
        long interval = now - anchorTime;
        if (value <= anchorFraction || interval < MIN_INTERVAL) {
            return;
        }
        double rate = (value - anchorFraction) / (interval / 1_000_000_000.0);
        estimate = estimate(value, rate, interval);
        previousRate = rate;
        previousInterval = interval;
        anchorFraction = value;
        anchorTime = now;
    }

    private Optional<Duration> estimate(double value, double rate, long interval) {
        if (previousRate <= 0 || interval + previousInterval < MIN_SPAN
                || rate / previousRate < 0.5 || rate / previousRate > 2) {
            return Optional.empty();
        }
        double seconds = (1 - value) / Math.min(rate, previousRate);
        return Double.isFinite(seconds) && seconds <= MAX_SECONDS
                ? Optional.of(Duration.ofSeconds((long) Math.ceil(seconds))) : Optional.empty();
    }

    Optional<Duration> current(long now) {
        return anchored && now - anchorTime < FRESHNESS ? estimate : Optional.empty();
    }
}
