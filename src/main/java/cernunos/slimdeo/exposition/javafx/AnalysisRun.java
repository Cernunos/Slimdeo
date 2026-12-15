// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.OptionalDouble;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javafx.animation.AnimationTimer;
import cernunos.slimdeo.application.batch.AnalysisObservations;
import cernunos.slimdeo.application.batch.AnalysisObservations.Snapshot;
import cernunos.slimdeo.application.batch.RunPreparation.Phase;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.domain.batch.BatchPlan;

/** Coalesces non-durable analysis observations on the JavaFX pulse, just like conversion progress. */
final class AnalysisRun {
    private final AtomicReference<Snapshot> pending = new AtomicReference<>();
    private final AnalysisObservations observations;
    private final AnimationTimer refresh;

    AnalysisRun(BatchPlan plan, Messages messages, Consumer<BatchRun.Progress> showProgress) {
        observations = new AnalysisObservations(plan, pending::set);
        refresh = new AnimationTimer() {
            @Override
            public void handle(long now) {
                observations.heartbeat();
                var snapshot = pending.getAndSet(null);
                if (snapshot != null) {
                    showProgress.accept(describe(plan, messages, snapshot));
                }
            }
        };
    }

    AnalysisObservations start() {
        refresh.start();
        return observations;
    }

    void finish() {
        refresh.stop();
        observations.close();
        pending.set(null);
    }

    static BatchRun.Progress describe(BatchPlan plan, Messages messages, Snapshot snapshot) {
        if (snapshot.row().isPresent()) {
            var row = snapshot.row().orElseThrow();
            String phase = row.step().filter(step -> step == ConversionStage.VALIDATING).isPresent()
                    ? messages.text("analysis.sourceCheck") : messages.phaseProgress(row);
            String source = plan.entries().get(row.index()).source().getFileName().toString();
            String label = messages.format("batch.progress", source, phase, snapshot.completed(), snapshot.total());
            return new BatchRun.Progress(ExecutionTimingText.describe(messages, label, row.timing()), row.progress());
        }
        var prep = snapshot.preparation().orElseThrow();
        String phase = messages.text(prep.phase() == Phase.ANALYSIS_TOOLS ? "analysis.starting" : "analysis.disk.title");
        return new BatchRun.Progress(ExecutionTimingText.describePreparation(messages, phase, prep.timing()), OptionalDouble.empty());
    }
}
