// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.Optional;
import java.util.function.Consumer;
import javafx.concurrent.Task;
import javafx.scene.control.ProgressBar;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.batch.RunPreparation;

import static cernunos.slimdeo.exposition.javafx.BackgroundTask.background;

/** Coalesces startup/reload preparation progress; has no conversion row or durable checkpoint. */
final class RestoreRun {
    @FunctionalInterface
    interface Work {
        Optional<Snapshot> restore(Consumer<RunPreparation> observations) throws Exception;
    }

    private final Messages messages;
    private final BatchFeedback feedback;
    private final ProgressBar progress;
    private final PreparationPulse pulse;

    RestoreRun(Messages messages, BatchFeedback feedback, ProgressBar progress) {
        this.messages = messages;
        this.feedback = feedback;
        this.progress = progress;
        pulse = new PreparationPulse(messages, update -> feedback.showProgress(progress, update));
    }

    Task<Optional<Snapshot>> start(Work work) {
        feedback.setText(messages.text("batch.restoring"));
        progress.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        var run = pulse.start();
        return background(() -> work.restore(run));
    }

    void finish() {
        pulse.finish();
    }

    boolean visibleWhile(boolean otherOperation) {
        return pulse.active() || otherOperation;
    }

    String accessibleText(boolean preview) {
        return messages.text(pulse.active() ? "batch.restoring"
                : preview ? "batch.import.accessible" : "batch.progress.accessible");
    }
}
