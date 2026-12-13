// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;

/** A forecast from excerpts, independent of the full-file evidence required to publish. */
public record Av1Analysis(int crf, BigDecimal sampledVmaf, OptionalLong estimatedVideoBytes, long sourceBytes,
                          boolean reachesSampleTarget, List<StageCost> costs, MkvSizeEstimate mkvSize) {
    public Av1Analysis {
        costs = List.copyOf(costs);
        Objects.requireNonNull(mkvSize);
    }

    public Av1Analysis(int crf, BigDecimal sampledVmaf, OptionalLong estimatedVideoBytes, long sourceBytes,
                       boolean reachesSampleTarget, List<StageCost> costs) {
        this(crf, sampledVmaf, estimatedVideoBytes, sourceBytes, reachesSampleTarget, costs,
                MkvSizeEstimate.Unavailable.MEASUREMENT_UNAVAILABLE);
    }
}
