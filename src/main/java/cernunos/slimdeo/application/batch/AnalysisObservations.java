// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.util.Optional;
import java.util.function.Consumer;
import cernunos.slimdeo.application.execution.WorkerWait.Operation;
import java.util.function.LongSupplier;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.domain.batch.BatchPlan;

/** Ephemeral draft-analysis observations using the conversion monitor's clock and measurement semantics.
 * Analysis results are estimates, never conversion publication states. */
public final class AnalysisObservations implements AnalyzeAv1Batch.Events, AutoCloseable {
    public record Snapshot(int completed, int total, Optional<Update> row, Optional<RunPreparation> preparation) { }

    private final int total;
    private final ExecutionMonitor monitor;
    private volatile int completed;

    public AnalysisObservations(BatchPlan plan, Consumer<Snapshot> sink) {
        this(plan, sink, System::nanoTime);
    }

    AnalysisObservations(BatchPlan plan, Consumer<Snapshot> sink, LongSupplier clock) {
        total = Math.toIntExact(plan.entries().stream().filter(AnalyzeAv1Batch::canAnalyze).count());
        monitor = new ExecutionMonitor(row -> sink.accept(new Snapshot(completed, total, Optional.of(row), Optional.empty())),
                prep -> sink.accept(new Snapshot(completed, total, Optional.empty(), Optional.of(prep))), clock);
    }

    @Override
    public void preparing(RunPreparation.Phase phase) {
        monitor.prepare(new RunPreparation(phase));
    }

    @Override
    public void rowStarted(int index) {
        monitor.accept(Update.step(index, ConversionStage.VALIDATING));
    }

    @Override
    public void progress(int index, ConvertAv1.Progress progress) {
        monitor.accept(Update.progress(index, progress));
    }

    @Override
    public void rowFinished() {
        monitor.endRow();
        completed++;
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
