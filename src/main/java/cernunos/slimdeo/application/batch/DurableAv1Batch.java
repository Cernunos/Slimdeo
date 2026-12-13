// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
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
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import cernunos.slimdeo.application.batch.BatchStoreException.Reason;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionWorkspace;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.EncodingAttempt;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.conversion.PassagePreview;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.desktop.DesktopFiles;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.files.BatchFiles.OutputStatus;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.application.history.AttemptHistory;
import cernunos.slimdeo.application.history.StoredAttempt;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.application.inspection.VideoInspector;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchQueue;
import cernunos.slimdeo.domain.batch.BatchQueue.Move;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.QualityTarget;

import static cernunos.slimdeo.application.batch.StoredRow.EXISTS;
import static cernunos.slimdeo.application.batch.StoredRow.OTHER;

/** Restores an approved plan and reconciles each output with the durable publication record. */
public final class DurableAv1Batch {
    private static final Set<String> TOOL_CHECK_ISSUES = Set.of("FFMPEG_MISSING", "FFPROBE_MISSING", "SVT_AV1_MISSING",
            "VMAF_MISSING", "TOOL_CHECK_FAILED");

    public record Snapshot(UUID id, BatchPlan plan, int targetVmaf, List<Update> updates, boolean resumable,
                           AudioMode audioMode, VideoTreatment videoTreatment, List<UUID> rowIds,
                           Optional<UUID> retryOf, List<Integer> executionOrder) {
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

        public Snapshot {
            updates = List.copyOf(updates);
            rowIds = List.copyOf(rowIds);
            executionOrder = List.copyOf(executionOrder);
            Objects.requireNonNull(videoTreatment);
            Objects.requireNonNull(retryOf);
            if (rowIds.size() != plan.entries().size()) {
                throw new IllegalArgumentException("The view requires one identity for each planned row");
            }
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

    public DurableAv1Batch(ConvertAv1Batch converter, BatchFiles files, VideoInspector inspector, BatchStore store) {
        this(converter, files, inspector, store, Optional.empty());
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
            return Optional.of(snapshot(recover(locked, active.orElseThrow(), true), true));
        }
    }

    public List<BatchHistory.Entry> history() throws IOException {
        try (var locked = store.open()) {
            return locked.history();
        }
    }

    public Snapshot restoreArchived(UUID batchId) throws IOException, InterruptedException {
        try (var locked = store.open()) {
            return snapshot(locked.loadArchived(batchId).orElseThrow(() -> new BatchStoreException(Reason.CHANGED)),
                    false);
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
            var previous = availableSlot(locked);
            start(locked, previous, StoredBatch.start(plan, vmafTarget, audioMode, videoTreatment), updates, control);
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
                    var identity = actions.retrySource(previousRow);
                    if (entry.sourceIdentity().filter(identity::equals).isEmpty()) {
                        throw new BatchActionException(BatchActionException.Reason.SOURCE_CHANGED);
                    }
                    previousRow.state().sourceSha256().ifPresent(proof -> proofs.put(entry.source(), proof));
                }
            }
            var next = StoredBatch.start(plan, vmafTarget, audioMode, treatment, Optional.of(origin.id()), proofs);
            start(locked, previous, next, updates, control);
        }
    }

    private static Optional<StoredBatch> availableSlot(BatchStore.Locked locked) throws IOException {
        var current = locked.load();
        if (current.filter(StoredBatch::resumable).isPresent()) {
            throw new BatchStoreException(Reason.UNFINISHED);
        }
        return current;
    }

    private void start(BatchStore.Locked locked, Optional<StoredBatch> previous, StoredBatch next,
                       Consumer<Update> updates, BatchRunControl control) throws IOException {
        if (previous.isPresent()) {
            locked.archiveActive(previous.orElseThrow().id(), Instant.now());
        }
        locked.replace(next);
        run(locked, next, updates, control);
    }

    public void resume(UUID expectedBatchId, Consumer<Update> updates) throws IOException, InterruptedException {
        resume(expectedBatchId, updates, new BatchRunControl(order -> { }));
    }

    public void resume(UUID expectedBatchId, Consumer<Update> updates, BatchRunControl control)
            throws IOException, InterruptedException {
        try (var locked = store.open()) {
            var batch = expected(locked, expectedBatchId);
            converter.recoverWorkspace();
            run(locked, recover(locked, batch, true), updates, control);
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

    private static StoredBatch report(BatchStore.Locked locked, UUID batchId) throws IOException {
        var archived = locked.loadArchived(batchId);
        if (archived.isPresent()) {
            return archived.orElseThrow();
        }
        return expected(locked, batchId);
    }

    private static StoredBatch expected(BatchStore.Locked locked, UUID expectedId) throws IOException {
        return locked.load().filter(batch -> batch.id().equals(expectedId))
                .orElseThrow(() -> new BatchStoreException(Reason.CHANGED));
    }

    private StoredBatch recover(BatchStore.Locked locked, StoredBatch batch, boolean recheckTools)
            throws IOException, InterruptedException {
        var rows = new ArrayList<>(batch.rows());
        boolean retryToolFailures = recheckTools && rows.stream().anyMatch(DurableAv1Batch::failedToolCheck)
                && converter.hasUsableTools();
        for (int index = 0; index < rows.size(); index++) {
            var stored = rows.get(index);
            var recovered = switch (stored.phase()) {
                case RUNNING -> interrupted(stored);
                case PREPARED -> reconcile(batch.plan().entries().get(index), stored);
                case FAILED -> retryToolFailures && failedToolCheck(stored)
                        ? new StoredRow(Phase.PENDING, Optional.empty(), stored.sourceSha256(), Optional.empty(),
                                Optional.empty())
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

    private StoredRow reconcile(BatchPlan.Entry entry, StoredRow prepared) throws IOException, InterruptedException {
        return switch (inspectVerifiedOutput(entry, prepared)) {
            case MATCHES -> new StoredRow(Phase.PUBLISHED, prepared.result(), prepared.sourceSha256(),
                    prepared.outputSha256(), Optional.empty());
            case MISSING -> files.inspectOutput(entry.outputRoot().orElseThrow(), entry.destination().orElseThrow())
                    == OutputStatus.AVAILABLE ? interrupted(prepared) : prepared;
            case REPLACED -> new StoredRow(Phase.CONFLICT, Optional.empty(), prepared.sourceSha256(), Optional.empty(),
                    Optional.of(EXISTS));
            case UNAVAILABLE -> prepared;
        };
    }

    private PublishedOutputStatus inspectVerifiedOutput(BatchPlan.Entry entry, StoredRow row)
            throws InterruptedException {
        return actions.inspectOutput(new BatchReportActions.Row(entry, row));
    }

    private static StoredRow interrupted(StoredRow row) {
        return new StoredRow(Phase.INTERRUPTED, Optional.empty(), row.sourceSha256(), Optional.empty(), Optional.empty());
    }

    private void run(BatchStore.Locked locked, StoredBatch batch, Consumer<Update> updates, BatchRunControl control)
            throws IOException {
        var recording = new Recorder(locked, batch);
        var queue = new BatchQueue(batch.executionOrder(), index -> recording.rows.get(index).waiting());
        control.showOrder(batch.executionOrder());
        converter.run(batch.plan(), batch.defaultRecipe(), () -> {
            boolean changed = false;
            for (var move : control.drainMoves()) {
                changed |= queue.move(move.index(), move.direction());
            }
            if (changed) {
                var order = queue.order();
                write(() -> locked.saveExecutionOrder(batch.id(), order));
                control.showOrder(order);
            }
            return control.finishRequested() ? OptionalInt.empty() : queue.next();
        }, updates, recording);
    }

    private Snapshot snapshot(StoredBatch batch, boolean active) throws InterruptedException {
        var updates = new ArrayList<Update>();
        for (int index = 0; index < batch.rows().size(); index++) {
            var row = batch.rows().get(index);
            if (row.phase() == Phase.BLOCKED) {
                continue;
            }
            State state = switch (row.phase()) {
                case PENDING -> State.NOT_RUN;
                case INTERRUPTED, PREPARED, RUNNING -> State.INTERRUPTED;
                case PUBLISHED -> State.PUBLISHED;
                case REJECTED -> State.REJECTED;
                case CONFLICT -> State.CONFLICT;
                case FAILED -> State.FAILED;
                case BLOCKED -> throw new IllegalStateException("Blocked entries cannot have conversion updates");
            };
            var entry = batch.plan().entries().get(index);
            Path destination = entry.destination().orElseThrow();
            Optional<IOException> error = row.phase() == Phase.PREPARED
                    ? Optional.of(new ConversionPreflightException(ConversionPreflightException.Reason.DESTINATION_UNAVAILABLE))
                    : row.issue().map(code -> restoredError(code, destination, row.detectedPixelFormat()));
            var outputStatus = row.phase() == Phase.PUBLISHED ? Optional.of(inspectVerifiedOutput(entry, row))
                    : Optional.<PublishedOutputStatus>empty();
            updates.add(new Update(index, state, Optional.empty(), row.result().filter(ignored -> row.phase() != Phase.PREPARED),
                    error, OptionalDouble.empty(), OptionalInt.empty(), outputStatus));
        }
        return new Snapshot(batch.id(), batch.plan(), batch.targetVmaf(), updates, active && batch.resumable(),
                batch.audioMode(), batch.videoTreatment(), batch.rowIds(), batch.retryOf(), batch.executionOrder());
    }

    private static String issue(IOException error) {
        return switch (error) {
            case ConversionPreflightException preflight -> preflight.reason().name();
            case UnsupportedSourceException unsupported -> unsupported.issueCode();
            case ConversionFailure failure -> failure.issueCode();
            case FileAlreadyExistsException conflict -> EXISTS;
            default -> OTHER;
        };
    }

    private static IOException restoredError(String code, Path destination, Optional<String> detectedPixelFormat) {
        var operationalFailure = ConversionFailure.fromIssue(code);
        if (operationalFailure.isPresent()) {
            return operationalFailure.orElseThrow();
        }
        var unsupported = UnsupportedSourceException.reasonForIssue(code);
        if (unsupported.isPresent()) {
            return detectedPixelFormat.map(UnsupportedSourceException::forPixelFormat)
                    .orElseGet(() -> new UnsupportedSourceException(unsupported.orElseThrow(), null));
        }
        return switch (code) {
            case EXISTS -> new FileAlreadyExistsException(destination.toString());
            case OTHER -> new IOException();
            default -> new ConversionPreflightException(ConversionPreflightException.Reason.valueOf(code));
        };
    }

    private final class Recorder implements ConvertAv1Batch.Recording {
        private final BatchStore.Locked locked;
        private final StoredBatch batch;
        private final List<StoredRow> rows;

        private Recorder(BatchStore.Locked locked, StoredBatch batch) {
            this.locked = locked;
            this.batch = batch;
            rows = new ArrayList<>(batch.rows());
        }

        @Override
        public void started(int index) throws IOException {
            update(index, new StoredRow(Phase.RUNNING, Optional.empty(), rows.get(index).sourceSha256(),
                    Optional.empty(), Optional.empty()));
        }

        @Override
        public ConvertAv1.Observer observe(int index, Path source, EncodingToolStatus tools) {
            return new ConvertAv1.Observer() {
                private Optional<VideoInfo> profile = Optional.empty();

                @Override
                public void sourceIdentified(Optional<String> sourceSha256) throws IOException, InterruptedException {
                    var previous = rows.get(index).sourceSha256();
                    if (previous.isPresent() && !previous.equals(sourceSha256)) {
                        throw new ConversionPreflightException(ConversionPreflightException.Reason.SOURCE_CHANGED);
                    }
                    update(index, new StoredRow(Phase.RUNNING, Optional.empty(), sourceSha256, Optional.empty(),
                            Optional.empty()));
                    profile = inspectSource(source);
                }

                @Override
                public void attempted(EncodingAttempt attempt) throws IOException {
                    var row = rows.get(index);
                    var recipe = batch.recipeFor(index);
                    var recorded = new StoredAttempt(batch.id(), index, recipe.targetVmaf(), Instant.now(), tools,
                            row.sourceSha256(), profile, attempt, recipe.audioMode(), recipe.videoTreatment().lut().isPresent());
                    write(() -> locked.record(recorded));
                }

                @Override
                public void beforePublication(ConversionWorkspace.Staging stage, Path candidate,
                                              Av1ConversionResult verifiedResult) throws IOException, InterruptedException {
                    String fingerprint = files.sha256(candidate);
                    update(index, new StoredRow(Phase.PREPARED, Optional.of(verifiedResult), rows.get(index).sourceSha256(),
                            Optional.of(fingerprint), Optional.empty()));
                }
            };
        }

        @Override
        public void finished(Update update) throws IOException {
            Phase phase = Phase.valueOf(update.state().name());
            var previous = rows.get(update.index());
            var outputHash = phase == Phase.PUBLISHED ? previous.outputSha256() : Optional.<String>empty();
            var error = update.error();
            var pixelFormat = error.filter(UnsupportedSourceException.class::isInstance)
                    .map(UnsupportedSourceException.class::cast)
                    .flatMap(UnsupportedSourceException::detectedPixelFormat);
            var stored = new StoredRow(phase, update.result(), previous.sourceSha256(), outputHash,
                    error.map(DurableAv1Batch::issue), pixelFormat);
            update(update.index(), stored);
        }

        private void update(int index, StoredRow row) throws IOException {
            write(() -> locked.saveRow(batch.id(), index, row));
            rows.set(index, row);
        }
    }

    private Optional<VideoInfo> inspectSource(Path source) throws InterruptedException {
        try {
            return Optional.of(inspector.inspect(source));
        } catch (IOException unavailable) {
            // Encodability is established by the conversion verifier. Profiles are supplemental evidence.
            return Optional.empty();
        }
    }

    private static void write(StoreWrite write) throws IOException {
        boolean interrupted = Thread.interrupted();
        try {
            write.perform();
        } catch (BatchStoreException failure) {
            throw failure;
        } catch (IOException failure) {
            throw new BatchStoreException(Reason.WRITE_FAILED, failure);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @FunctionalInterface
    private interface StoreWrite {
        void perform() throws IOException;
    }
}
