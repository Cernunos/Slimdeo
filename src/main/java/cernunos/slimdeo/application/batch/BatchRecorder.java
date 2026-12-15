// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionWorkspace;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.EncodingAttempt;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.history.StoredAttempt;
import cernunos.slimdeo.application.inspection.MediaDiagnostic;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.application.inspection.VideoInspector;

import static cernunos.slimdeo.application.batch.StoredRow.EXISTS;
import static cernunos.slimdeo.application.batch.StoredRow.OTHER;

/** Commits row transitions and their source evidence within the batch worker's lock. */
final class BatchRecorder implements ConvertAv1Batch.Recording {
    private final BatchStore.Locked locked;
    private final StoredBatch batch;
    private final BatchFiles files;
    private final VideoInspector inspector;
    private final List<StoredRow> rows;

    BatchRecorder(BatchStore.Locked locked, StoredBatch batch, BatchFiles files, VideoInspector inspector) {
        this.locked = locked;
        this.batch = batch;
        this.files = files;
        this.inspector = inspector;
        rows = new ArrayList<>(batch.rows());
    }

    boolean waiting(int index) {
        return rows.get(index).waiting();
    }

    boolean resumable() {
        return rows.stream().anyMatch(StoredRow::resumable);
    }

    void saveExecutionOrder(List<Integer> order) throws IOException {
        write(() -> locked.saveExecutionOrder(batch.id(), order));
    }

    @Override
    public void started(int index) throws IOException {
        update(index, rows.get(index).withoutOutcome(Phase.RUNNING));
    }

    @Override
    public ConvertAv1.Observer observe(int index, Path source, EncodingToolStatus tools) {
        return new ConvertAv1.Observer() {
            private Optional<VideoInfo> profile = Optional.empty();

            @Override
            public void sourceIdentified(Optional<String> sourceSha256) throws IOException, InterruptedException {
                var previous = rows.get(index);
                if (previous.sourceSha256().isPresent() && !previous.sourceSha256().equals(sourceSha256)) {
                    throw new ConversionPreflightException(ConversionPreflightException.Reason.SOURCE_CHANGED);
                }
                var identified = new StoredRow(Phase.RUNNING, Optional.empty(), sourceSha256, Optional.empty(),
                        Optional.empty()).withMediaDiagnostic(sourceSha256.isPresent() ? previous.mediaDiagnostic() : Optional.empty());
                update(index, identified);
                profile = inspectSource(source);
                var diagnostic = profile.map(MediaDiagnostic::from).or(identified::mediaDiagnostic);
                if (!diagnostic.equals(identified.mediaDiagnostic())) {
                    update(index, identified.withMediaDiagnostic(diagnostic));
                }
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
                                          Av1ConversionResult verifiedResult, Consumer<ReadProgress> read)
                    throws IOException, InterruptedException {
                String fingerprint = files.sha256(candidate, read);
                var row = rows.get(index);
                update(index, new StoredRow(Phase.PREPARED, Optional.of(verifiedResult), row.sourceSha256(),
                        Optional.of(fingerprint), Optional.empty()).withMediaDiagnostic(row.mediaDiagnostic()));
            }
        };
    }

    @Override
    public void finished(Update update) throws IOException {
        Phase phase = Phase.valueOf(update.state().name());
        var previous = rows.get(update.index());
        var outputHash = phase == Phase.PUBLISHED ? previous.outputSha256() : Optional.<String>empty();
        var error = update.error();
        var refusal = error.filter(UnsupportedSourceException.class::isInstance)
                .map(UnsupportedSourceException.class::cast);
        var issue = error.map(BatchRecorder::issue);
        var diagnostic = issue.filter(ConversionPreflightException.Reason.SOURCE_CHANGED.name()::equals).isPresent()
                ? Optional.<MediaDiagnostic>empty() : previous.mediaDiagnostic();
        var stored = new StoredRow(phase, update.result(), previous.sourceSha256(), outputHash,
                issue, refusal.flatMap(UnsupportedSourceException::detectedPixelFormat),
                refusal.flatMap(UnsupportedSourceException::detectedTrack), diagnostic);
        update(update.index(), stored);
    }

    private void update(int index, StoredRow row) throws IOException {
        write(() -> locked.saveRow(batch.id(), index, row));
        rows.set(index, row);
    }

    private Optional<VideoInfo> inspectSource(Path source) throws InterruptedException {
        try {
            return Optional.of(inspector.inspect(source));
        } catch (IOException unavailable) {
            // Encodability is established by the conversion verifier. Profiles are supplemental evidence.
            return Optional.empty();
        }
    }

    static String issue(IOException error) {
        return switch (error) {
            case ConversionPreflightException preflight -> preflight.reason().name();
            case UnsupportedSourceException unsupported -> unsupported.issueCode();
            case ConversionFailure failure -> failure.issueCode();
            case FileAlreadyExistsException conflict -> EXISTS;
            default -> OTHER;
        };
    }

    private static void write(StoreWrite write) throws IOException {
        boolean interrupted = Thread.interrupted();
        try {
            write.perform();
        } catch (BatchStoreException failure) {
            throw failure;
        } catch (IOException failure) {
            throw new BatchStoreException(BatchStoreException.Reason.WRITE_FAILED, failure);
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
