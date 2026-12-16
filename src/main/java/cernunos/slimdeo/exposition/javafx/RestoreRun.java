// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.Optional;
import java.util.function.Consumer;
import javafx.concurrent.Task;
import javafx.scene.control.ProgressBar;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.batch.RunPreparation;
import cernunos.slimdeo.application.batch.PreparationDiagnostics;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Scope;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Status;

import static cernunos.slimdeo.exposition.javafx.BackgroundTask.background;

/** Coalesces startup/reload preparation progress; without creating a conversion row. */
final class RestoreRun {
    @FunctionalInterface
    interface Work {
        Optional<Snapshot> restore(Consumer<RunPreparation> observations) throws Exception;
    }

    private final Messages messages;
    private final BatchFeedback feedback;
    private final ProgressBar progress;
    private final PreparationPulse pulse;

    RestoreRun(Messages messages, BatchFeedback feedback, ProgressBar progress, PreparationDiagnostics diagnostics) {
        this.messages = messages;
        this.feedback = feedback;
        this.progress = progress;
        pulse = new PreparationPulse(messages, update -> feedback.showProgress(progress, update), diagnostics, Scope.RESTORE);
    }

    Task<Optional<Snapshot>> start(Work work) {
        feedback.setText(messages.text("batch.restoring"));
        progress.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        var run = pulse.start();
        return background(() -> run.observeWork(() -> work.restore(run)));
    }

    void finish(Status status) {
        pulse.finish(status);
    }

    boolean visibleWhile(boolean otherOperation) {
        return pulse.active() || otherOperation;
    }

    String accessibleText(boolean preview) {
        return messages.text(pulse.active() ? "batch.restoring"
                : preview ? "batch.import.accessible" : "batch.progress.accessible");
    }
}
