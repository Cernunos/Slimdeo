// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;
import io.github.cernunos.slimdeo.domain.QualityTarget;

public record StoredBatch(UUID id, int targetVmaf, BatchPlan plan, List<StoredRow> rows, AudioMode audioMode,
                          VideoTreatment videoTreatment, List<UUID> rowIds, Optional<UUID> retryOf) {
    public StoredBatch(UUID id, int targetVmaf, BatchPlan plan, List<StoredRow> rows) {
        this(id, targetVmaf, plan, rows, AudioMode.COPY);
    }

    public StoredBatch(UUID id, int targetVmaf, BatchPlan plan, List<StoredRow> rows, AudioMode audioMode) {
        this(id, targetVmaf, plan, rows, audioMode, VideoTreatment.PRESERVE);
    }

    public StoredBatch(UUID id, int targetVmaf, BatchPlan plan, List<StoredRow> rows, AudioMode audioMode,
                       VideoTreatment videoTreatment) {
        this(id, targetVmaf, plan, rows, audioMode, videoTreatment, legacyRowIds(id, rows.size()));
    }

    public StoredBatch(UUID id, int targetVmaf, BatchPlan plan, List<StoredRow> rows, AudioMode audioMode,
                       VideoTreatment videoTreatment, List<UUID> rowIds) {
        this(id, targetVmaf, plan, rows, audioMode, videoTreatment, rowIds, Optional.empty());
    }

    public StoredBatch {
        Objects.requireNonNull(id);
        Objects.requireNonNull(audioMode);
        Objects.requireNonNull(videoTreatment);
        Objects.requireNonNull(retryOf);
        if (retryOf.filter(id::equals).isPresent()) {
            throw new IllegalArgumentException("A batch cannot be its own origin");
        }
        QualityTarget.forPoints(targetVmaf);
        rows = List.copyOf(rows);
        rowIds = List.copyOf(rowIds);
        if (plan.entries().size() != rows.size() || rowIds.size() != rows.size()
                || Set.copyOf(rowIds).size() != rows.size()) {
            throw new IllegalArgumentException("The plan requires one distinct identity and state for each row");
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
        return start(plan, targetVmaf, audioMode, videoTreatment, Optional.empty(), Map.of());
    }

    static StoredBatch start(BatchPlan plan, int targetVmaf, AudioMode audioMode, VideoTreatment videoTreatment,
                             Optional<UUID> retryOf, Map<Path, String> sourceProofs) {
        var rows = plan.entries().stream().map(entry -> {
            if (!entry.ready()) {
                return StoredRow.in(Phase.BLOCKED);
            }
            return new StoredRow(Phase.PENDING, Optional.empty(), Optional.ofNullable(sourceProofs.get(entry.source())),
                    Optional.empty(), Optional.empty());
        }).toList();
        var identities = rows.stream().map(ignored -> UUID.randomUUID()).toList();
        return new StoredBatch(UUID.randomUUID(), targetVmaf, plan, rows, audioMode, videoTreatment, identities, retryOf);
    }

    /** Existing snapshots identify rows by their original position in an immutable plan. */
    public static List<UUID> legacyRowIds(UUID batchId, int rowCount) {
        Objects.requireNonNull(batchId);
        return IntStream.range(0, rowCount).mapToObj(index -> UUID.nameUUIDFromBytes(
                ("slimdeo/row:" + batchId + ":" + index).getBytes(StandardCharsets.UTF_8))).toList();
    }

    StoredBatch withRows(List<StoredRow> recovered) {
        return new StoredBatch(id, targetVmaf, plan, recovered, audioMode, videoTreatment, rowIds, retryOf);
    }

    public boolean resumable() {
        return rows.stream().anyMatch(StoredRow::resumable);
    }
}
