// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.OptionalLong;

/** A forecast from excerpts, independent of the full-file evidence required to publish. */
public record Av1Analysis(int crf, BigDecimal sampledVmaf, OptionalLong estimatedVideoBytes, long sourceBytes,
                          boolean reachesSampleTarget, List<StageCost> costs) {
    public Av1Analysis {
        costs = List.copyOf(costs);
    }
}
