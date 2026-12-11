// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

public record VmafMeasurement(String modelName, String modelVersion, BigDecimal score, Coverage coverage,
                              OptionalLong frameCount, Optional<PassageQuality> passages) {
    public enum Coverage {
        FULL_FILE,
        EXCERPTS
    }

    public VmafMeasurement {
        Objects.requireNonNull(modelName, "modelName");
        Objects.requireNonNull(modelVersion, "modelVersion");
        Objects.requireNonNull(score, "score");
        Objects.requireNonNull(coverage, "coverage");
        Objects.requireNonNull(frameCount, "frameCount");
        Objects.requireNonNull(passages, "passages");
        if (modelName.isBlank() || modelVersion.isBlank()) {
            throw new IllegalArgumentException("The VMAF model and its version are required");
        }
        if (score.signum() < 0 || score.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("The VMAF score must be between 0 and 100");
        }
        if (frameCount.isPresent() && frameCount.orElseThrow() <= 0) {
            throw new IllegalArgumentException("A reported frame count must be positive");
        }
        if (passages.isPresent()) {
            PassageQuality passage = passages.orElseThrow();
            if (coverage != Coverage.FULL_FILE || frameCount.isEmpty()
                    || passage.firstFrame() > frameCount.orElseThrow() - passage.frameCount()) {
                throw new IllegalArgumentException("Passage quality must refer to frames within the full measurement");
            }
        }
    }

    public VmafMeasurement(String modelName, String modelVersion, BigDecimal score, Coverage coverage,
                           OptionalLong frameCount) {
        this(modelName, modelVersion, score, coverage, frameCount, Optional.empty());
    }

    public VmafMeasurement(String modelName, String modelVersion, BigDecimal score, Coverage coverage) {
        this(modelName, modelVersion, score, coverage, OptionalLong.empty());
    }
}
