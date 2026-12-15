// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import cernunos.slimdeo.application.batch.BatchStoreException.Reason;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.PassagePreview;
import cernunos.slimdeo.application.desktop.DesktopFiles;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.files.BatchFiles.OutputStatus;
import cernunos.slimdeo.application.history.AttemptHistory;
import cernunos.slimdeo.application.inspection.VideoInspector;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchQueue;
import cernunos.slimdeo.domain.batch.BatchQueue.Move;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.QualityTarget;

import static cernunos.slimdeo.application.batch.BatchReportActions.report;
import static cernunos.slimdeo.application.batch.StoredRow.EXISTS;

/** Restores an approved plan and reconciles each output with the durable publication record. */
public final class DurableAv1Batch {
    private static final Set<String> TOOL_CHECK_ISSUES = Set.of("FFMPEG_MISSING", "FFPROBE_MISSING", "SVT_AV1_MISSING",
            "VMAF_MISSING", "TOOL_CHECK_FAILED");

    public record Snapshot(UUID id, BatchPlan plan, int targetVmaf, List<Update> updates, boolean resumable,
                           AudioMode audioMode, VideoTreatment videoTreatment, List<UUID> rowIds,
                           Optional<UUID> retryOf, List<Integer> executionOrder, BatchOutcome outcome) {
        public Snapshot(UUID id, BatchPlan plan, int targetVmaf, List<Update> updates, boolean resumable) {
            this(id, plan, targetVmaf, updates, resumable, AudioMode.COPY);
        }

        public Snapshot(UUID id, BatchPlan plan, int targetVmaf, List<Update> updates, boolean resumable,
                        AudioMode audioMode) {
            this(id, plan, targetVmaf, updates, resumable, audioMode, VideoTreatment.PRESERVE);
        }

        public Snapshot(UUID id, BatchPlan plan, int targetVmaf, List<Update> updates, boolean resumable,
                        AudioMode audioMode, VideoTreatment videoTreatment) {
            this(id, plan, targetVmaf, updates, resumable, audioMode, videoTreatment,
                    StoredBatch.legacyRowIds(id, plan.entries().size()), Optional.empty());
        }

        public Snapshot(UUID id, BatchPlan plan, int targetVmaf, List<Update> updates, boolean resumable,
                        AudioMode audioMode, VideoTreatment videoTreatment, List<UUID> rowIds,
                        Optional<UUID> retryOf) {
            this(id, plan, targetVmaf, updates, resumable, audioMode, videoTreatment, rowIds, retryOf,
                    StoredBatch.defaultExecutionOrder(plan));
        }

        public Snapshot(UUID id, BatchPlan plan, int targetVmaf, List<Update> updates, boolean resumable,
                        AudioMode audioMode, VideoTreatment videoTreatment, List<UUID> rowIds,
                        Optional<UUID> retryOf, List<Integer> executionOrder) {
            this(id, plan, targetVmaf, updates, resumable, audioMode, videoTreatment, rowIds, retryOf, executionOrder,
                    BatchOutcome.from(plan, new BatchRecipe(targetVmaf, audioMode, videoTreatment), updates, ignored -> Optional.empty()));
        }

        public Snapshot {
            updates = List.copyOf(updates);
            rowIds = List.copyOf(rowIds);
            executionOrder = List.copyOf(executionOrder);
            Objects.requireNonNull(videoTreatment);
            Objects.requireNonNull(retryOf);
            Objects.requireNonNull(outcome);
            if (rowIds.size() != plan.entries().size()) {
                throw new IllegalArgumentException("The view requires one identity for each planned row");
            }
        }

        public BatchSavings savings() {
            return outcome.savings();
        }
    }

    public record RetryDraft(UUID originBatchId, List<UUID> rowIds, List<Path> sources, int targetVmaf,
                             AudioMode audioMode, VideoTreatment videoTreatment, Map<Path, BatchRecipe> recipes) {
        public RetryDraft(UUID originBatchId, List<UUID> rowIds, List<Path> sources, int targetVmaf,
                          AudioMode audioMode, VideoTreatment videoTreatment) {
            this(originBatchId, rowIds, sources, targetVmaf, audioMode, videoTreatment, Map.of());
        }

        public RetryDraft {
            Objects.requireNonNull(originBatchId);
            Objects.requireNonNull(audioMode);
            Objects.requireNonNull(videoTreatment);
            QualityTarget.forPoints(targetVmaf);
            rowIds = List.copyOf(rowIds);
            sources = List.copyOf(sources);
            recipes = Map.copyOf(recipes);
        }
    }

    private final ConvertAv1Batch converter;
    private final BatchFiles files;
    private final VideoInspector inspector;
    private final BatchStore store;
    private final BatchReportActions actions;
    private final DurableBatchExecution execution;

    public DurableAv1Batch(ConvertAv1Batch converter, BatchFiles files, VideoInspector inspector, BatchStore store) {
        this(converter, files, inspector, store, Optional.empty());
    }

    public Path executionCheckpointPath() {
        return store.executionCheckpointPath();
    }

    public DurableAv1Batch(ConvertAv1Batch converter, BatchFiles files, VideoInspector inspector, BatchStore store,
                           DesktopFiles desktop) {
        this(converter, files, inspector, store, Optional.of(desktop));
    }

    private DurableAv1Batch(ConvertAv1Batch converter, BatchFiles files, VideoInspector inspector, BatchStore store,
                            Optional<DesktopFiles> desktop) {
        this.converter = converter;
        this.files = files;
        this.inspector = inspector;
        this.store = store;
        actions = new BatchReportActions(files, desktop);
        execution = new DurableBatchExecution(converter, files, inspector);
    }

    public List<Integer> supportedTargets() {
        return converter.supportedTargets();
    }

    public Optional<Snapshot> restore() throws IOException, InterruptedException {
        try (var locked = store.open()) {
            var active = locked.load();
            converter.recoverWorkspace();
            if (active.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(BatchSnapshotProjection.from(recover(locked, active.orElseThrow(), true), true, actions));
        }
    }

    public List<BatchHistory.Entry> history() throws IOException {
        try (var locked = store.open()) {
            return locked.history();
        }
    }

    public Snapshot restoreArchived(UUID batchId) throws IOException, InterruptedException {
        try (var locked = store.open()) {
            return BatchSnapshotProjection.from(
                    locked.loadArchived(batchId).orElseThrow(() -> new BatchStoreException(Reason.CHANGED)), false, actions);
        }
    }

    public void deleteArchived(UUID batchId) throws IOException {
        try (var locked = store.open()) {
            locked.deleteArchived(batchId);
        }
    }

    public void start(BatchPlan plan, int vmafTarget, Consumer<Update> updates) throws IOException {
        start(plan, vmafTarget, AudioMode.COPY, updates);
    }

    public void start(BatchPlan plan, int vmafTarget, AudioMode audioMode, Consumer<Update> updates) throws IOException {
        start(plan, vmafTarget, audioMode, VideoTreatment.PRESERVE, updates);
    }

    public void start(BatchPlan plan, int vmafTarget, AudioMode audioMode, VideoTreatment videoTreatment,
                      Consumer<Update> updates) throws IOException {
        start(plan, vmafTarget, audioMode, videoTreatment, updates, new BatchRunControl(order -> { }));
    }

    public void start(BatchPlan plan, int vmafTarget, AudioMode audioMode, VideoTreatment videoTreatment,
                      Consumer<Update> updates, BatchRunControl control) throws IOException {
        try (var locked = store.open()) {
            execution.execute(locked, updates, control, ignored -> DurableBatchExecution.approve(locked,
                    availableSlot(locked), StoredBatch.start(plan, vmafTarget, audioMode, videoTreatment)));
        }
    }

    public RetryDraft prepareRetry(UUID batchId, List<UUID> rowIds) throws IOException, InterruptedException {
        try (var locked = store.open()) {
            availableSlot(locked);
            var origin = report(locked, batchId);
            var sources = new LinkedHashSet<Path>();
            var recipes = new HashMap<Path, BatchRecipe>();
            for (var row : BatchReportActions.selectedRows(origin, rowIds)) {
                actions.retrySource(row);
                if (sources.add(row.entry().source())) {
                    row.entry().recipeOverride().ifPresent(recipe -> recipes.put(row.entry().source(), recipe));
                }
            }
            return new RetryDraft(batchId, rowIds, List.copyOf(sources), origin.targetVmaf(), origin.audioMode(),
                    origin.videoTreatment(), recipes);
        }
    }

    public void startRetry(RetryDraft retry, BatchPlan plan, int vmafTarget, AudioMode audioMode,
                           VideoTreatment treatment, Consumer<Update> updates) throws IOException, InterruptedException {
        startRetry(retry, plan, vmafTarget, audioMode, treatment, updates, new BatchRunControl(order -> { }));
    }

    public void startRetry(RetryDraft retry, BatchPlan plan, int vmafTarget, AudioMode audioMode,
                           VideoTreatment treatment, Consumer<Update> updates, BatchRunControl control)
            throws IOException, InterruptedException {
        try (var locked = store.open()) {
            execution.execute(locked, updates, control, observations -> {
                var phase = new RunPreparation(RunPreparation.Phase.RETRY_CHECKS);
                observations.accept(phase);
                var previous = availableSlot(locked);
                var origin = report(locked, retry.originBatchId());
                var selected = new HashMap<Path, BatchReportActions.Row>();
                for (var row : BatchReportActions.selectedRows(origin, retry.rowIds())) {
                    selected.putIfAbsent(row.entry().source(), row);
                }
                if (!selected.keySet().equals(new HashSet<>(retry.sources())) || plan.readyCount() == 0) {
                    throw new BatchActionException(BatchActionException.Reason.RETRY_SELECTION_CHANGED);
                }
                var proofs = new HashMap<Path, String>();
                for (var entry : plan.entries()) {
                    var previousRow = selected.remove(entry.source());
                    if (previousRow == null) {
                        throw new BatchActionException(BatchActionException.Reason.RETRY_SELECTION_CHANGED);
                    }
                    if (entry.ready()) {
                        observations.accept(phase);
                        var identity = actions.retrySource(previousRow, read -> observations.accept(phase.reading(read)));
                        if (entry.sourceIdentity().filter(identity::equals).isEmpty()) {
                            throw new BatchActionException(BatchActionException.Reason.SOURCE_CHANGED);
                        }
                        previousRow.state().sourceSha256().ifPresent(proof -> proofs.put(entry.source(), proof));
                    }
                }
                var next = StoredBatch.start(plan, vmafTarget, audioMode, treatment, Optional.of(origin.id()), proofs);
                return DurableBatchExecution.approve(locked, previous, next);
            });
        }
    }

    private static Optional<StoredBatch> availableSlot(BatchStore.Locked locked) throws IOException {
        var current = locked.load();
        if (current.filter(StoredBatch::resumable).isPresent()) {
            throw new BatchStoreException(Reason.UNFINISHED);
        }
        return current;
    }

    public void resume(UUID expectedBatchId, Consumer<Update> updates) throws IOException, InterruptedException {
        resume(expectedBatchId, updates, new BatchRunControl(order -> { }));
    }

    public void resume(UUID expectedBatchId, Consumer<Update> updates, BatchRunControl control)
            throws IOException, InterruptedException {
        try (var locked = store.open()) {
            execution.execute(locked, updates, control, observations -> {
                var batch = expected(locked, expectedBatchId);
                observations.accept(new RunPreparation(RunPreparation.Phase.RECOVER_WORKSPACE));
                converter.recoverWorkspace();
                var phase = new RunPreparation(RunPreparation.Phase.RECOVER_QUEUE);
                observations.accept(phase);
                return recover(locked, batch, true, read -> observations.accept(phase.reading(read)));
            });
        }
    }

    /** Reorders a waiting row in the saved batch. The active worker owns any in-flight reorder. */
    public List<Integer> movePending(UUID expectedBatchId, UUID rowId, Move direction) throws IOException {
        Objects.requireNonNull(direction);
        try (var locked = store.open()) {
            var batch = expected(locked, expectedBatchId);
            int index = batch.rowIds().indexOf(rowId);
            var queue = new BatchQueue(batch.executionOrder(), rowIndex -> batch.rows().get(rowIndex).waiting());
            if (index < 0 || !queue.waiting(index)) {
                throw new BatchStoreException(Reason.CHANGED);
            }
            if (queue.move(index, direction)) {
                locked.saveExecutionOrder(batch.id(), queue.order());
            }
            return queue.order();
        }
    }

    public void archive(UUID expectedBatchId) throws IOException, InterruptedException {
        try (var locked = store.open()) {
            var active = expected(locked, expectedBatchId);
            converter.recoverWorkspace();
            recover(locked, active, false);
            locked.archiveActive(expectedBatchId, Instant.now());
        }
    }

    public void export(Path destination) throws IOException {
        try (var locked = store.open()) {
            locked.export(destination);
        }
    }

    public void exportDiagnosticReport(UUID batchId, Path destination) throws IOException, InterruptedException {
        StoredBatch batch;
        try (var locked = store.open()) {
            batch = report(locked, batchId);
        }
        var diagnostic = BatchDiagnosticReport.capture(batch, actions, inspector);
        try (var locked = store.open()) {
            locked.exportDiagnosticReport(destination, diagnostic);
        }
    }

    public AttemptHistory.Snapshot observedSettings() throws IOException {
        AttemptHistory.Journal journal;
        try (var locked = store.open()) {
            journal = locked.readAttemptHistory();
        }
        return AttemptHistory.summarize(journal);
    }

    public void purge() throws IOException {
        try (var locked = store.open()) {
            locked.purge();
        }
    }

    public void purgeAttempts() throws IOException {
        try (var locked = store.open()) {
            locked.purgeAttempts();
        }
    }

    public void openPublished(UUID batchId, UUID rowId) throws IOException, InterruptedException {
        try (var locked = store.open()) {
            actions.openPublished(BatchReportActions.selectedRow(report(locked, batchId), rowId));
        }
    }

    public void openSource(UUID batchId, UUID rowId) throws IOException, InterruptedException {
        try (var locked = store.open()) {
            actions.openSource(BatchReportActions.selectedRow(report(locked, batchId), rowId));
        }
    }

    public void showDestinationFolder(UUID batchId, UUID rowId) throws IOException {
        try (var locked = store.open()) {
            actions.showDestinationFolder(BatchReportActions.selectedRow(report(locked, batchId), rowId));
        }
    }

    public PassagePreview.Comparison comparePublished(UUID batchId, UUID rowId, PassagePreview preview,
                                                     PassagePreview.Position position)
            throws IOException, InterruptedException {
        try (var locked = store.open()) {
            var batch = report(locked, batchId);
            return actions.compare(batch, BatchReportActions.selectedRow(batch, rowId), preview, position);
        }
    }

    public PassagePreview.Comparison comparePublished(UUID expectedBatchId, int rowIndex, PassagePreview preview,
                                                     PassagePreview.Position position)
            throws IOException, InterruptedException {
        try (var locked = store.open()) {
            var batch = expected(locked, expectedBatchId);
            if (rowIndex < 0 || rowIndex >= batch.rows().size()) {
                throw new BatchStoreException(Reason.CHANGED);
            }
            return actions.compare(batch, BatchReportActions.rowAt(batch, rowIndex), preview, position);
        }
    }

    private static StoredBatch expected(BatchStore.Locked locked, UUID expectedId) throws IOException {
        return locked.load().filter(batch -> batch.id().equals(expectedId))
                .orElseThrow(() -> new BatchStoreException(Reason.CHANGED));
    }

    private StoredBatch recover(BatchStore.Locked locked, StoredBatch batch, boolean recheckTools)
            throws IOException, InterruptedException {
        return recover(locked, batch, recheckTools, ignored -> { });
    }

    private StoredBatch recover(BatchStore.Locked locked, StoredBatch batch, boolean recheckTools,
                                Consumer<ReadProgress> read) throws IOException, InterruptedException {
        var rows = new ArrayList<>(batch.rows());
        boolean retryToolFailures = recheckTools && rows.stream().anyMatch(DurableAv1Batch::failedToolCheck)
                && converter.hasUsableTools();
        for (int index = 0; index < rows.size(); index++) {
            var stored = rows.get(index);
            var recovered = switch (stored.phase()) {
                case RUNNING -> stored.withoutOutcome(Phase.INTERRUPTED);
                case PREPARED -> reconcile(batch.plan().entries().get(index), stored, read);
                case FAILED -> retryToolFailures && failedToolCheck(stored)
                        ? stored.withoutOutcome(Phase.PENDING)
                        : stored;
                default -> stored;
            };
            if (!stored.equals(recovered)) {
                locked.saveRow(batch.id(), index, recovered);
                rows.set(index, recovered);
            }
        }
        return batch.withRows(rows);
    }

    private static boolean failedToolCheck(StoredRow row) {
        return row.phase() == Phase.FAILED && row.issue().filter(code -> TOOL_CHECK_ISSUES.contains(code)
                || ConversionFailure.fromIssue(code).filter(failure ->
                        failure.reason() == ConversionFailure.Reason.TOOL_CHECK_TIMEOUT).isPresent()).isPresent();
    }

    private StoredRow reconcile(BatchPlan.Entry entry, StoredRow prepared, Consumer<ReadProgress> read)
            throws IOException, InterruptedException {
        return switch (actions.inspectOutput(new BatchReportActions.Row(entry, prepared), read)) {
            case MATCHES -> new StoredRow(Phase.PUBLISHED, prepared.result(), prepared.sourceSha256(),
                    prepared.outputSha256(), Optional.empty()).withMediaDiagnostic(prepared.mediaDiagnostic());
            case MISSING -> files.inspectOutput(entry.outputRoot().orElseThrow(), entry.destination().orElseThrow())
                    == OutputStatus.AVAILABLE ? prepared.withoutOutcome(Phase.INTERRUPTED) : prepared;
            case REPLACED -> new StoredRow(Phase.CONFLICT, Optional.empty(), prepared.sourceSha256(), Optional.empty(),
                    Optional.of(EXISTS)).withMediaDiagnostic(prepared.mediaDiagnostic());
            case UNAVAILABLE -> prepared;
        };
    }

}
