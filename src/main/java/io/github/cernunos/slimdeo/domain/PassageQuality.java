// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Objects;

/** Per-frame percentile and weakest window relative to the first decoded video frame. */
public record PassageQuality(BigDecimal percentile5, BigDecimal worstScore, Duration start, Duration duration,
                             long firstFrame, long frameCount) {
    public PassageQuality {
        requireScore(percentile5);
        requireScore(worstScore);
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(duration, "duration");
        if (start.isNegative() || duration.isNegative() || duration.isZero() || firstFrame < 0 || frameCount <= 0) {
            throw new IllegalArgumentException("The passage must contain frames and have a positive duration");
        }
    }

    private static void requireScore(BigDecimal score) {
        Objects.requireNonNull(score, "score");
        if (score.signum() < 0 || score.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("The VMAF score must be between 0 and 100");
        }
    }
}
