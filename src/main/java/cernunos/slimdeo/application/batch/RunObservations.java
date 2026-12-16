// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.execution.WorkerWait.Binding;

/** Connects one timing projection to presentation and worker-owned diagnostics throughout a run. */
final class RunObservations implements AutoCloseable {
    private final BatchRunControl control;
    private final ExecutionCheckpoint checkpoint;
    private final ExecutionMonitor monitor;
    private final AtomicReference<Update> latestRow = new AtomicReference<>();
    private final AtomicReference<RunPreparation> latestPreparation = new AtomicReference<>();

    RunObservations(BatchRunControl control, ExecutionCheckpoint checkpoint, Consumer<Update> updates) {
        this.control = control;
        this.checkpoint = checkpoint;
        monitor = new ExecutionMonitor(update -> {
            if (update.timing().filter(ExecutionTiming::heartbeat).isEmpty()) {
                latestRow.set(update);
            }
            updates.accept(update);
        }, preparation -> {
            if (preparation.timing().filter(ExecutionTiming::heartbeat).isEmpty()) {
                latestPreparation.set(preparation);
            }
            control.showPreparation(preparation);
        }, System::nanoTime);
        control.connect(monitor);
    }

    Binding bindWorker() {
        return monitor.bindWorker();
    }

    void preparing(RunPreparation preparation) {
        monitor.prepare(preparation);
        checkpoint.observe(latestPreparation.get());
    }

    void prepared() {
        monitor.prepared();
    }

    void row(Update update) {
        monitor.accept(update);
        // Persistence never takes place under the monitor delivery lock or on a presentation pulse.
        checkpoint.observe(latestRow.get());
    }

    @Override
    public void close() {
        control.disconnect();
        monitor.close();
    }
}
