// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import javafx.animation.AnimationTimer;
import javafx.concurrent.Task;
import io.github.cernunos.slimdeo.application.BatchPlan;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.Update;

/** Transmet les événements du worker à JavaFX à chaque rafraîchissement. */
final class BatchRun {
    private final BatchPlan plan;
    private final long readyCount;
    private final int target;
    private final Messages messages;
    private final Consumer<Update> showRow;
    private final Consumer<String> showProgress;
    private final ConcurrentLinkedQueue<Update> pending = new ConcurrentLinkedQueue<>();
    private final AnimationTimer refresh;
    private int completed;
    private int published;
    private int notRun;

    BatchRun(BatchPlan plan, int target, Messages messages, Consumer<Update> showRow, Consumer<String> showProgress) {
        this.plan = plan;
        readyCount = plan.readyCount();
        this.target = target;
        this.messages = messages;
        this.showRow = showRow;
        this.showProgress = showProgress;
        refresh = new AnimationTimer() {
            @Override
            public void handle(long now) {
                showPendingUpdates();
            }
        };
    }

    Task<Void> start(ConvertAv1Batch converter) {
        refresh.start();
        return new Task<>() {
            @Override
            protected Void call() {
                converter.run(plan, target, pending::add);
                return null;
            }
        };
    }

    void finish() {
        refresh.stop();
        showPendingUpdates();
    }

    String summary() {
        return messages.format("batch.summary", published, completed - published, notRun,
                plan.entries().size() - readyCount);
    }

    private void showPendingUpdates() {
        Update update;
        while ((update = pending.poll()) != null) {
            showRow.accept(update);
            switch (update.state()) {
                case RUNNING -> showProgress.accept(progress(update));
                case PUBLISHED -> {
                    completed++;
                    published++;
                }
                case INTERRUPTED, NOT_RUN -> notRun++;
                default -> completed++;
            }
        }
    }

    private String progress(Update update) {
        var source = plan.entries().get(update.index()).source().getFileName().toString();
        return messages.format("batch.progress", source, messages.batchUpdate(update), completed, readyCount);
    }
}
