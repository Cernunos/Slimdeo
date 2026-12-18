// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.function.Consumer;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;

import static cernunos.slimdeo.application.batch.StoredRow.EXISTS;
import static cernunos.slimdeo.application.batch.StoredRow.OTHER;

/** Reconstructs the shared batch result using the durable decisions and current output proofs. */
final class BatchSnapshotProjection {
    private BatchSnapshotProjection() {
    }

    static Snapshot from(StoredBatch batch, boolean active, BatchReportActions actions) throws InterruptedException {
        return from(batch, active, actions, ignored -> { });
    }

    static Snapshot from(StoredBatch batch, boolean active, BatchReportActions actions, Consumer<RunPreparation> observations)
            throws InterruptedException {
        return project(batch, active, (index, row) -> Optional.of(actions.inspectRecoveryOutput(row, observations)));
    }

    static Snapshot fromDisplayed(StoredBatch batch, Snapshot displayed) throws BatchStoreException, InterruptedException {
        if (!batch.id().equals(displayed.id()) || !batch.plan().equals(displayed.plan())
                || !batch.rowIds().equals(displayed.rowIds())) {
            throw new BatchStoreException(BatchStoreException.Reason.CHANGED);
        }
        var updates = new HashMap<Integer, Update>();
        displayed.updates().forEach(update -> updates.put(update.index(), update));
        return project(batch, false, (index, row) -> Optional.ofNullable(updates.get(index))
                .filter(update -> update.state() == State.PUBLISHED && update.result().equals(row.state().result()))
                .flatMap(Update::outputStatus));
    }

    @FunctionalInterface
    private interface OutputObservation {
        Optional<PublishedOutputStatus> observe(int index, BatchReportActions.Row row) throws InterruptedException;
    }

    private static Snapshot project(StoredBatch batch, boolean active, OutputObservation observed)
            throws InterruptedException {
        var updates = new ArrayList<Update>();
        var rows = batch.rows();
        for (int index = 0; index < rows.size(); index++) {
            if (rows.get(index).phase() != Phase.BLOCKED) {
                updates.add(update(index, BatchReportActions.rowAt(batch, index), observed));
            }
        }
        var outcome = BatchOutcome.from(batch.plan(), batch.defaultRecipe(),
                updates, index -> rows.get(index).mediaDiagnostic());
        return new Snapshot(batch.id(), batch.plan(), batch.targetVmaf(), updates, active && batch.resumable(),
                batch.audioMode(), batch.videoTreatment(), batch.rowIds(), batch.retryOf(), batch.executionOrder(), outcome);
    }

    private static Update update(int index, BatchReportActions.Row row, OutputObservation observed)
            throws InterruptedException {
        var stored = row.state();
        Path destination = row.entry().destination().orElseThrow();
        Optional<IOException> error = stored.phase() == Phase.PREPARED
                ? Optional.of(new ConversionPreflightException(ConversionPreflightException.Reason.DESTINATION_UNAVAILABLE))
                : stored.issue().map(code -> restoredError(code, destination, stored));
        var outputStatus = stored.phase() == Phase.PUBLISHED ? observed.observe(index, row)
                : Optional.<PublishedOutputStatus>empty();
        return new Update(index, state(stored.phase()), Optional.empty(), stored.result().filter(ignored -> stored.phase() != Phase.PREPARED),
                error, OptionalDouble.empty(), OptionalInt.empty(), outputStatus);
    }

    private static State state(Phase phase) {
        return switch (phase) {
            case PENDING -> State.NOT_RUN;
            case INTERRUPTED, PREPARED, RUNNING -> State.INTERRUPTED;
            case PUBLISHED -> State.PUBLISHED;
            case REJECTED -> State.REJECTED;
            case CONFLICT -> State.CONFLICT;
            case FAILED -> State.FAILED;
            case BLOCKED -> throw new IllegalStateException("Blocked entries cannot have conversion updates");
        };
    }

    private static IOException restoredError(String code, Path destination, StoredRow row) {
        var operationalFailure = ConversionFailure.fromIssue(code);
        if (operationalFailure.isPresent()) {
            return operationalFailure.orElseThrow();
        }
        var unsupported = UnsupportedSourceException.reasonForIssue(code);
        if (unsupported.isPresent()) {
            return UnsupportedSourceException.restored(unsupported.orElseThrow(), row.detectedPixelFormat(), row.detectedTrack());
        }
        return switch (code) {
            case EXISTS -> new FileAlreadyExistsException(destination.toString());
            case OTHER -> new IOException();
            default -> new ConversionPreflightException(ConversionPreflightException.Reason.valueOf(code));
        };
    }
}
