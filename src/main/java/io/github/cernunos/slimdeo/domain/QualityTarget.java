// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.math.BigDecimal;

public enum QualityTarget {
    VMAF_95(95),
    VMAF_98(98),
    VMAF_99(99);

    private final BigDecimal minimumScore;

    QualityTarget(int minimumScore) {
        this.minimumScore = BigDecimal.valueOf(minimumScore);
    }

    public BigDecimal minimumScore() {
        return minimumScore;
    }
}
