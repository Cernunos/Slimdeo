// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.time.Duration;
import java.util.Objects;
import java.util.OptionalLong;

/** Time spent in a stage and the highest logical staging size observed during it. */
public record StageCost(ConvertAv1.Step step, Duration elapsed, OptionalLong observedTemporaryBytes) {
    public StageCost {
        Objects.requireNonNull(step);
        Objects.requireNonNull(elapsed);
        if (elapsed.isNegative() || observedTemporaryBytes.orElse(0) < 0) {
            throw new IllegalArgumentException("Stage costs must be nonnegative");
        }
    }
}
