// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

public record StoredBatch(UUID id, int targetVmaf, BatchPlan plan, List<StoredRow> rows, AudioMode audioMode,
                          VideoTreatment videoTreatment, List<UUID> rowIds, Optional<UUID> retryOf,
                          List<Integer> executionOrder) {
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

    public StoredBatch(UUID id, int targetVmaf, BatchPlan plan, List<StoredRow> rows, AudioMode audioMode,
                       VideoTreatment videoTreatment, List<UUID> rowIds, Optional<UUID> retryOf) {
        this(id, targetVmaf, plan, rows, audioMode, videoTreatment, rowIds, retryOf, defaultExecutionOrder(plan));
    }

    public StoredBatch {
        Objects.requireNonNull(id);
        Objects.requireNonNull(audioMode);
        Objects.requireNonNull(videoTreatment);
        Objects.requireNonNull(retryOf);
        if (retryOf.filter(id::equals).isPresent()) {
            throw new IllegalArgumentException("A batch cannot be its own origin");
        }
        var defaults = new BatchRecipe(targetVmaf, audioMode, videoTreatment);
        rows = List.copyOf(rows);
        rowIds = List.copyOf(rowIds);
        executionOrder = List.copyOf(executionOrder);
        if (plan.entries().size() != rows.size() || rowIds.size() != rows.size()
                || Set.copyOf(rowIds).size() != rows.size()) {
            throw new IllegalArgumentException("The plan requires one distinct identity and state for each row");
        }
        if (!plan.acceptsExecutionOrder(executionOrder)) {
            throw new IllegalArgumentException("The execution order must contain each ready row exactly once");
        }
        for (int index = 0; index < rows.size(); index++) {
            requireCompatibleRow(plan.entries().get(index), defaults, rows.get(index));
        }
    }

    /** Checks a separately stored row against the approved plan. */
    public void requireCompatibleRow(int index, StoredRow row) {
        requireCompatibleRow(plan.entries().get(index), defaultRecipe(), row);
    }

    private static void requireCompatibleRow(BatchPlan.Entry entry, BatchRecipe defaults, StoredRow row) {
        if ((row.phase() == Phase.BLOCKED) == entry.ready()) {
            throw new IllegalArgumentException("The state does not match the row's eligibility");
        }
        var recipe = entry.recipeOr(defaults);
        if (row.result().filter(result -> result.targetVmaf() != recipe.targetVmaf()
                || entry.destination().filter(result.destination()::equals).isEmpty()
                || result.publicationReceipt().filter(receipt -> !receipt.recipe().matches(recipe)).isPresent()).isPresent()) {
            throw new IllegalArgumentException("The result does not match the approved plan");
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

    public static List<Integer> defaultExecutionOrder(BatchPlan plan) {
        return plan.readyOrder();
    }

    public StoredBatch withRows(List<StoredRow> recovered) {
        return new StoredBatch(id, targetVmaf, plan, recovered, audioMode, videoTreatment, rowIds, retryOf,
                executionOrder);
    }

    public StoredBatch withExecutionOrder(List<Integer> order) {
        return new StoredBatch(id, targetVmaf, plan, rows, audioMode, videoTreatment, rowIds, retryOf, order);
    }

    public BatchRecipe defaultRecipe() {
        return new BatchRecipe(targetVmaf, audioMode, videoTreatment);
    }

    public BatchRecipe recipeFor(int index) {
        return plan.entries().get(index).recipeOr(defaultRecipe());
    }

    public boolean resumable() {
        return rows.stream().anyMatch(StoredRow::resumable);
    }
}
