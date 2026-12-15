// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.util.Optional;
import java.util.OptionalDouble;
import cernunos.slimdeo.application.files.ReadProgress;

/** Run-level work before a conversion row owns the execution; deliberately has no fake row index. */
public record RunPreparation(Phase phase, Optional<ReadProgress> read, Optional<ExecutionTiming> timing) {
    public enum Phase { APPROVING, RETRY_CHECKS, RECOVER_WORKSPACE, RECOVER_QUEUE, ANALYSIS_TOOLS, ANALYSIS_SPACE }

    public RunPreparation(Phase phase) {
        this(phase, Optional.empty(), Optional.empty());
    }

    RunPreparation reading(ReadProgress progress) {
        return new RunPreparation(phase, Optional.of(progress), Optional.empty());
    }

    RunPreparation withTiming(ExecutionTiming observation) {
        return new RunPreparation(phase, read, Optional.of(observation));
    }

    public OptionalDouble fraction() {
        return read.map(ReadProgress::fraction).orElseGet(OptionalDouble::empty);
    }
}
