// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javafx.animation.AnimationTimer;
import javafx.concurrent.Task;
import javafx.scene.control.ProgressBar;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.batch.PreparationObservations;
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
    private final AtomicReference<RunPreparation> pending = new AtomicReference<>();
    private PreparationObservations observations;
    private final AnimationTimer refresh = new AnimationTimer() {
        @Override
        public void handle(long now) {
            observations.heartbeat();
            var value = pending.getAndSet(null);
            if (value != null) {
                var update = BatchRun.preparationProgress(messages, value);
                feedback.setText(update.text());
                progress.setProgress(update.fraction().orElse(ProgressBar.INDETERMINATE_PROGRESS));
            }
        }
    };

    RestoreRun(Messages messages, BatchFeedback feedback, ProgressBar progress) {
        this.messages = messages;
        this.feedback = feedback;
        this.progress = progress;
    }

    Task<Optional<Snapshot>> start(Work work) {
        feedback.setText(messages.text("batch.restoring"));
        progress.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        var run = new PreparationObservations(pending::set);
        observations = run;
        refresh.start();
        return background(() -> work.restore(run));
    }

    void finish() {
        if (observations != null) {
            refresh.stop();
            observations.close();
            observations = null;
            pending.set(null);
        }
    }

    boolean visibleWhile(boolean otherOperation) {
        return observations != null || otherOperation;
    }

    String accessibleText(boolean preview) {
        return messages.text(observations != null ? "batch.restoring"
                : preview ? "batch.import.accessible" : "batch.progress.accessible");
    }
}
