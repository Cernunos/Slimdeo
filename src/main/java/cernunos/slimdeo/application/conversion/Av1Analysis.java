// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import cernunos.slimdeo.domain.conversion.WorkspaceForecast;

/** A forecast from excerpts, independent of the full-file evidence required to publish. */
public record Av1Analysis(int crf, BigDecimal sampledVmaf, OptionalLong estimatedVideoBytes, long sourceBytes,
                          boolean reachesSampleTarget, List<StageCost> costs, MkvSizeEstimate mkvSize,
                          Optional<WorkspaceEvidence> workspaceEvidence, boolean boundedPreflight) {
    public record WorkspaceEvidence(WorkspaceForecast.Sample media, long preparedBytes, long sampledMkvBytes) { }

    public Av1Analysis {
        costs = List.copyOf(costs);
        Objects.requireNonNull(mkvSize);
        Objects.requireNonNull(workspaceEvidence);
    }

    public Av1Analysis(int crf, BigDecimal sampledVmaf, OptionalLong estimatedVideoBytes, long sourceBytes,
                       boolean reachesSampleTarget, List<StageCost> costs, MkvSizeEstimate mkvSize) {
        this(crf, sampledVmaf, estimatedVideoBytes, sourceBytes, reachesSampleTarget, costs, mkvSize, Optional.empty());
    }

    public Av1Analysis(int crf, BigDecimal sampledVmaf, OptionalLong estimatedVideoBytes, long sourceBytes,
                       boolean reachesSampleTarget, List<StageCost> costs, MkvSizeEstimate mkvSize,
                       Optional<WorkspaceEvidence> workspaceEvidence) {
        this(crf, sampledVmaf, estimatedVideoBytes, sourceBytes, reachesSampleTarget, costs, mkvSize, workspaceEvidence, false);
    }

    public Av1Analysis(int crf, BigDecimal sampledVmaf, OptionalLong estimatedVideoBytes, long sourceBytes,
                       boolean reachesSampleTarget, List<StageCost> costs) {
        this(crf, sampledVmaf, estimatedVideoBytes, sourceBytes, reachesSampleTarget, costs,
                MkvSizeEstimate.Unavailable.MEASUREMENT_UNAVAILABLE);
    }

    static Av1Analysis fromSample(int crf, Av1Encoder.Sample sample, long sourceBytes, boolean reachesTarget,
                                  List<StageCost> costs, MkvSizeEstimate mkv, Av1Verifier.PreparedSource source,
                                  OptionalLong preparedBytes) {
        var workspace = workspaceEvidence(sample, mkv, source, preparedBytes);
        return new Av1Analysis(crf, sample.score(), sample.estimatedVideoBytes(), sourceBytes, reachesTarget,
                costs, mkv, workspace, source.boundedPreflight());
    }

    private static Optional<WorkspaceEvidence> workspaceEvidence(Av1Encoder.Sample sample, MkvSizeEstimate mkv,
                                                                  Av1Verifier.PreparedSource source,
                                                                  OptionalLong preparedBytes) {
        if (!(mkv instanceof MkvSizeEstimate.Range) || preparedBytes.isEmpty() || sample.videoMkvSample().isEmpty()) {
            return Optional.empty();
        }
        return source.workspaceSample().map(media ->
                new WorkspaceEvidence(media, preparedBytes.orElseThrow(), sample.videoMkvSample().orElseThrow().encodedBytes()));
    }
}
