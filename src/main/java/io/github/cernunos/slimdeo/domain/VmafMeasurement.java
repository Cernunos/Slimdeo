// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.math.BigDecimal;
import java.util.Objects;

public record VmafMeasurement(String modelName, String modelVersion, BigDecimal score, Coverage coverage) {
    public enum Coverage {
        FULL_FILE,
        EXCERPTS
    }

    public VmafMeasurement {
        Objects.requireNonNull(modelName, "modelName");
        Objects.requireNonNull(modelVersion, "modelVersion");
        Objects.requireNonNull(score, "score");
        Objects.requireNonNull(coverage, "coverage");
        if (modelName.isBlank() || modelVersion.isBlank()) {
            throw new IllegalArgumentException("The VMAF model and its version are required");
        }
        if (score.signum() < 0 || score.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("The VMAF score must be between 0 and 100");
        }
    }
}
