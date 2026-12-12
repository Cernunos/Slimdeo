// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import io.github.cernunos.slimdeo.application.BatchFiles.OutputStatus;
import io.github.cernunos.slimdeo.application.BatchFiles.PublishedOutputStatus;
import io.github.cernunos.slimdeo.application.BatchStoreException.Reason;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.State;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.Update;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;

import static io.github.cernunos.slimdeo.application.StoredRow.EXISTS;
import static io.github.cernunos.slimdeo.application.StoredRow.OTHER;

/** Restores an approved plan and reconciles each output with the durable publication record. */
public final class DurableAv1Batch {
    private static final Set<String> TOOL_CHECK_ISSUES = Set.of("FFMPEG_MISSING", "FFPROBE_MISSING", "SVT_AV1_MISSING",
            "VMAF_MISSING", "TOOL_CHECK_FAILED");

    public record Snapshot(UUID id, BatchPlan plan, int targetVmaf, List<Update> updates, boolean resumable,
                           AudioMode audioMode, VideoTreatment videoTreatment) {
        public Snapshot(UUID id, BatchPlan plan, int targetVmaf, List<Update> updates, boolean resumable) {
            this(id, plan, targetVmaf, updates, resumable, AudioMode.COPY);
        }

        public Snapshot(UUID id, BatchPlan plan, int targetVmaf, List<Update> updates, boolean resumable,
                        AudioMode audioMode) {
            this(id, plan, targetVmaf, updates, resumable, audioMode, VideoTreatment.PRESERVE);
        }

        public Snapshot {
            updates = List.copyOf(updates);
            Objects.requireNonNull(videoTreatment);
        }
    }

    private final ConvertAv1Batch converter;
    private final BatchFiles files;
    private final VideoInspector inspector;
    private final BatchStore store;

    public DurableAv1Batch(ConvertAv1Batch converter, BatchFiles files, VideoInspector inspector, BatchStore store) {
        this.converter = converter;
        this.files = files;
        this.inspector = inspector;
        this.store = store;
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
            return Optional.of(snapshot(recover(locked, active.orElseThrow())));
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
        try (var locked = store.open()) {
            if (locked.load().filter(StoredBatch::resumable).isPresent()) {
                throw new BatchStoreException(Reason.UNFINISHED);
            }
            var batch = StoredBatch.start(plan, vmafTarget, audioMode, videoTreatment);
            locked.replace(batch);
            run(locked, batch, updates);
        }
    }

    public void resume(UUID expectedBatchId, Consumer<Update> updates) throws IOException, InterruptedException {
        try (var locked = store.open()) {
            var batch = expected(locked, expectedBatchId);
            converter.recoverWorkspace();
            run(locked, recover(locked, batch), updates);
        }
    }

    public void discard(UUID expectedBatchId) throws IOException {
        try (var locked = store.open()) {
            expected(locked, expectedBatchId);
            locked.discard();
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

    public PassagePreview.Comparison comparePublished(UUID expectedBatchId, int rowIndex, PassagePreview preview,
                                                     PassagePreview.Position position)
            throws IOException, InterruptedException {
        try (var locked = store.open()) {
            var batch = expected(locked, expectedBatchId);
            if (rowIndex < 0 || rowIndex >= batch.rows().size()) {
                throw new BatchStoreException(Reason.CHANGED);
            }
            var row = batch.rows().get(rowIndex);
            var entry = batch.plan().entries().get(rowIndex);
            var passage = row.result().flatMap(Av1ConversionResult::passage);
            if (row.phase() != Phase.PUBLISHED || passage.isEmpty()) {
                throw new BatchStoreException(Reason.CHANGED);
            }
            if (batch.videoTreatment().lut().isPresent()) {
                throw new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_LUT_UNAVAILABLE);
            }
            Path source = entry.sourceIdentity().orElseThrow().canonicalPath();
            Path destination = entry.destination().orElseThrow();
            var sourceIdentity = previewIdentity(source);
            var outputIdentity = previewIdentity(destination);
            requirePreviewMatch(source, row.sourceSha256());
            if (inspectVerifiedOutput(entry, row) != PublishedOutputStatus.MATCHES) {
                throw new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED);
            }
            var comparison = preview.compare(source, destination, passage.orElseThrow(), position);
            if (!sourceIdentity.equals(previewIdentity(source)) || !outputIdentity.equals(previewIdentity(destination))) {
                throw new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED);
            }
            return comparison;
        }
    }

    private BatchFiles.FileIdentity previewIdentity(Path path) throws ConversionPreflightException {
        Optional<BatchFiles.FileIdentity> observed;
        try {
            observed = files.sourceIdentity(path);
        } catch (IOException unavailable) {
            throw new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED, unavailable);
        }
        return observed.orElseThrow(() ->
                new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED));
    }

    private void requirePreviewMatch(Path path, Optional<String> hash) throws IOException, InterruptedException {
        if (hash.isPresent()) {
            try {
                if (hash.orElseThrow().equals(files.sha256(path))) {
                    return;
                }
            } catch (IOException unreadable) {
                throw new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED,
                        unreadable);
            }
        }
        throw new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED);
    }

    private static StoredBatch expected(BatchStore.Locked locked, UUID expectedId) throws IOException {
        return locked.load().filter(batch -> batch.id().equals(expectedId))
                .orElseThrow(() -> new BatchStoreException(Reason.CHANGED));
    }

    private StoredBatch recover(BatchStore.Locked locked, StoredBatch batch) throws IOException, InterruptedException {
        var rows = new ArrayList<>(batch.rows());
        boolean retryToolFailures = rows.stream().anyMatch(DurableAv1Batch::failedToolCheck) && converter.hasUsableTools();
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
        return new StoredBatch(batch.id(), batch.targetVmaf(), batch.plan(), rows, batch.audioMode(),
                batch.videoTreatment());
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
        return files.inspectPublishedOutput(entry.outputRoot().orElseThrow(), entry.destination().orElseThrow(),
                row.outputSha256().orElseThrow(), row.result().orElseThrow().candidateBytes());
    }

    private static StoredRow interrupted(StoredRow row) {
        return new StoredRow(Phase.INTERRUPTED, Optional.empty(), row.sourceSha256(), Optional.empty(), Optional.empty());
    }

    private void run(BatchStore.Locked locked, StoredBatch batch, Consumer<Update> updates) throws IOException {
        var recording = new Recorder(locked, batch);
        converter.run(batch.plan(), batch.targetVmaf(), batch.audioMode(), batch.videoTreatment(), index -> {
            var phase = batch.rows().get(index).phase();
            return phase == Phase.PENDING || phase == Phase.INTERRUPTED;
        }, updates, recording);
    }

    private Snapshot snapshot(StoredBatch batch) throws InterruptedException {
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
        return new Snapshot(batch.id(), batch.plan(), batch.targetVmaf(), updates, batch.resumable(), batch.audioMode(),
                batch.videoTreatment());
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
        private final UUID batchId;
        private final int targetVmaf;
        private final AudioMode audioMode;
        private final boolean lutApplied;
        private final List<StoredRow> rows;

        private Recorder(BatchStore.Locked locked, StoredBatch batch) {
            this.locked = locked;
            batchId = batch.id();
            targetVmaf = batch.targetVmaf();
            audioMode = batch.audioMode();
            lutApplied = batch.videoTreatment().lut().isPresent();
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
                    var recorded = new StoredAttempt(batchId, index, targetVmaf, Instant.now(), tools, row.sourceSha256(),
                            profile, attempt, audioMode, lutApplied);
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
            write(() -> locked.saveRow(batchId, index, row));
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
