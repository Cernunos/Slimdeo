// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.util.function.Consumer;
import cernunos.slimdeo.application.execution.WorkerWait.Operation;
import java.util.function.LongSupplier;

/** Non-durable, run-level observation lifecycle for preparation outside a conversion. */
public final class PreparationObservations implements Consumer<RunPreparation>, AutoCloseable {
    private final ExecutionMonitor monitor;

    public PreparationObservations(Consumer<RunPreparation> sink) {
        this(sink, System::nanoTime);
    }

    PreparationObservations(Consumer<RunPreparation> sink, LongSupplier clock) {
        monitor = new ExecutionMonitor(ignored -> { }, sink, clock);
    }

    @Override
    public void accept(RunPreparation preparation) {
        monitor.prepare(preparation);
    }

    public <T, E extends Exception> T observeWork(Operation<T, E> work) throws E {
        return monitor.observeWork(work);
    }

    public void heartbeat() {
        monitor.heartbeat();
    }

    @Override
    public void close() {
        monitor.close();
    }
}
