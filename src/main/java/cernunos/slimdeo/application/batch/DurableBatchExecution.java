// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.OptionalInt;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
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
        StoredBatch prepare() throws IOException, E;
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
        try {
            var batch = preparation.prepare();
            checkpoint.prepared(batch.rows().size());
            var recording = new BatchRecorder(locked, batch, files, inspector);
            run(batch, recording, updates, control, checkpoint);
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

    private void run(StoredBatch batch, BatchRecorder recording, Consumer<Update> updates, BatchRunControl control,
                     ExecutionCheckpoint checkpoint) throws IOException {
        var queue = new BatchQueue(batch.executionOrder(), recording::waiting);
        control.showOrder(batch.executionOrder());
        var latest = new AtomicReference<Update>();
        try (var monitor = new ExecutionMonitor(update -> {
            if (update.timing().filter(ExecutionTiming::heartbeat).isEmpty()) {
                latest.set(update);
            }
            updates.accept(update);
        })) {
            control.connect(monitor);
            try {
                converter.run(batch.plan(), batch.defaultRecipe(), () -> next(queue, recording, control), raw -> {
                    monitor.accept(raw);
                    // Never write on a JavaFX pulse or while the monitor's delivery lock is held.
                    checkpoint.observe(latest.get());
                }, recording);
            } finally {
                control.disconnect();
            }
        }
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
