// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.util.Optional;
import java.util.OptionalDouble;
import cernunos.slimdeo.application.files.ReadProgress;

/** Run-level work before a conversion row owns the execution; deliberately has no fake row index. */
public record RunPreparation(Phase phase, Optional<ReadProgress> read, Optional<ExecutionTiming> timing,
                             Optional<DiscoveryProgress> discovery) {
    public enum Phase { APPROVING, RETRY_CHECKS, RECOVER_WORKSPACE, RECOVER_QUEUE, ANALYSIS_TOOLS, ANALYSIS_SPACE,
        DISCOVERY_SELECTION, DISCOVERY_SCAN, DISCOVERY_CONTENT, DISCOVERY_IDENTITIES, DISCOVERY_PROOFS,
        DISCOVERY_DESTINATIONS }

    public RunPreparation(Phase phase) {
        this(phase, Optional.empty(), Optional.empty(), Optional.empty());
    }

    public RunPreparation(Phase phase, Optional<ReadProgress> read, Optional<ExecutionTiming> timing) {
        this(phase, read, timing, Optional.empty());
    }

    RunPreparation discovering(DiscoveryProgress progress) {
        return new RunPreparation(phase, read, Optional.empty(), Optional.of(progress));
    }

    RunPreparation reading(ReadProgress progress) {
        return new RunPreparation(phase, Optional.of(progress), Optional.empty(), discovery);
    }

    RunPreparation withTiming(ExecutionTiming observation) {
        return new RunPreparation(phase, read, Optional.of(observation), discovery);
    }

    public OptionalDouble fraction() {
        return read.map(ReadProgress::fraction)
                .orElseGet(() -> discovery.map(DiscoveryProgress::fraction).orElseGet(OptionalDouble::empty));
    }

    /** Counts are activity evidence, not bytes or comparable-duration operations. */
    long measuredUnits() {
        return read.map(ReadProgress::bytesRead).orElseGet(() -> discovery.map(DiscoveryProgress::units).orElse(0L));
    }
}
