// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.OptionalInt;
import java.time.Instant;
import java.util.function.Consumer;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.ExecutionCheckpoint.Status;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.inspection.VideoInspector;
import cernunos.slimdeo.domain.batch.BatchQueue;

/** Owns the execution lifecycle under the same lock as the durable queue. */
final class DurableBatchExecution {
    @FunctionalInterface
    interface Preparation<E extends Exception> {
        StoredBatch prepare(Consumer<RunPreparation> observations) throws IOException, E;
    }

    private final ConvertAv1Batch converter;
    private final BatchFiles files;
    private final VideoInspector inspector;

    DurableBatchExecution(ConvertAv1Batch converter, BatchFiles files, VideoInspector inspector) {
        this.converter = converter;
        this.files = files;
        this.inspector = inspector;
    }

    static StoredBatch approve(BatchStore.Locked locked, Optional<StoredBatch> previous, StoredBatch next)
            throws IOException {
        if (previous.isPresent()) {
            locked.archiveActive(previous.orElseThrow().id(), Instant.now());
        }
        locked.replace(next);
        return next;
    }

    <E extends Exception> void execute(BatchStore.Locked locked, Consumer<Update> updates, BatchRunControl control,
                                       Preparation<E> preparation) throws IOException, E {
        var checkpoint = new ExecutionCheckpoint(locked);
        try (var observations = new RunObservations(control, checkpoint, updates);
             var binding = observations.bindWorker()) {
            observations.preparing(new RunPreparation(RunPreparation.Phase.APPROVING));
            var batch = preparation.prepare(observations::preparing);
            observations.prepared();
            checkpoint.prepared(batch.rows().size());
            var recording = new BatchRecorder(locked, batch, files, inspector);
            run(batch, recording, control, observations);
            checkpoint.finish(status(recording));
        } catch (UncheckedIOException failure) {
            checkpoint.failed(failure.getCause());
            throw failure.getCause();
        } catch (Exception failure) {
            checkpoint.failed(failure);
            throw failure;
        }
    }

    private static Status status(BatchRecorder recording) {
        if (Thread.currentThread().isInterrupted()) {
            return Status.CANCELLED;
        }
        return recording.resumable() ? Status.PAUSED : Status.COMPLETE;
    }

    private void run(StoredBatch batch, BatchRecorder recording, BatchRunControl control,
                     RunObservations observations) throws IOException {
        var queue = new BatchQueue(batch.executionOrder(), recording::waiting);
        control.showOrder(batch.executionOrder());
        converter.run(batch.plan(), batch.defaultRecipe(), () -> next(queue, recording, control),
                observations::row, recording);
    }

    private static OptionalInt next(BatchQueue queue, BatchRecorder recording, BatchRunControl control)
            throws IOException {
        boolean changed = false;
        for (var move : control.drainMoves()) {
            changed |= queue.move(move.index(), move.direction());
        }
        if (changed) {
            var order = queue.order();
            recording.saveExecutionOrder(order);
            control.showOrder(order);
        }
        return control.finishRequested() ? OptionalInt.empty() : queue.next();
    }
}
