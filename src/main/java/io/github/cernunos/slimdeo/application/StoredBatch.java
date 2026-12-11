// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;
import io.github.cernunos.slimdeo.domain.QualityTarget;

public record StoredBatch(UUID id, int targetVmaf, BatchPlan plan, List<StoredRow> rows, AudioMode audioMode,
                          VideoTreatment videoTreatment) {
    public StoredBatch(UUID id, int targetVmaf, BatchPlan plan, List<StoredRow> rows) {
        this(id, targetVmaf, plan, rows, AudioMode.COPY);
    }

    public StoredBatch(UUID id, int targetVmaf, BatchPlan plan, List<StoredRow> rows, AudioMode audioMode) {
        this(id, targetVmaf, plan, rows, audioMode, VideoTreatment.PRESERVE);
    }

    public StoredBatch {
        Objects.requireNonNull(id);
        Objects.requireNonNull(audioMode);
        Objects.requireNonNull(videoTreatment);
        QualityTarget.forPoints(targetVmaf);
        rows = List.copyOf(rows);
        if (plan.entries().size() != rows.size()) {
            throw new IllegalArgumentException("The state must match every row of the plan");
        }
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            var entry = plan.entries().get(index);
            boolean blocked = row.phase() == Phase.BLOCKED;
            if (blocked == entry.ready()) {
                throw new IllegalArgumentException("The state does not match the row's eligibility");
            }
            if (row.result().filter(result -> result.targetVmaf() != targetVmaf
                    || entry.destination().filter(result.destination()::equals).isEmpty()).isPresent()) {
                throw new IllegalArgumentException("The result does not match the approved plan");
            }
        }
    }

    static StoredBatch start(BatchPlan plan, int targetVmaf, AudioMode audioMode, VideoTreatment videoTreatment) {
        var rows = plan.entries().stream().map(entry -> StoredRow.in(entry.ready() ? Phase.PENDING : Phase.BLOCKED))
                .toList();
        return new StoredBatch(UUID.randomUUID(), targetVmaf, plan, rows, audioMode, videoTreatment);
    }

    public boolean resumable() {
        return rows.stream().anyMatch(StoredRow::resumable);
    }
}
