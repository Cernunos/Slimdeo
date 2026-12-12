// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javafx.animation.AnimationTimer;
import javafx.concurrent.Task;
import io.github.cernunos.slimdeo.application.BatchPlan;
import io.github.cernunos.slimdeo.application.BatchRunControl;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.Update;

/** Transmet les événements du worker à JavaFX à chaque rafraîchissement. */
final class BatchRun {
    @FunctionalInterface
    interface Work {
        void run(Consumer<Update> updates, BatchRunControl control) throws IOException, InterruptedException;
    }

    record Progress(String text, OptionalDouble fraction) {
    }

    private final BatchPlan plan;
    private final long readyCount;
    private final Messages messages;
    private final Consumer<Update> showRow;
    private final Consumer<Progress> showProgress;
    private final Consumer<List<Integer>> showOrder;
    private final ConcurrentLinkedQueue<Update> pending = new ConcurrentLinkedQueue<>();
    private final AtomicReference<List<Integer>> pendingOrder = new AtomicReference<>();
    private final BatchRunControl control = new BatchRunControl(pendingOrder::set);
    private final AnimationTimer refresh;
    private final Set<Integer> completed = new HashSet<>();

    BatchRun(BatchPlan plan, List<Update> previousUpdates, Messages messages, Consumer<Update> showRow,
             Consumer<Progress> showProgress, Consumer<List<Integer>> showOrder) {
        this.plan = plan;
        readyCount = plan.readyCount();
        this.messages = messages;
        this.showRow = showRow;
        this.showProgress = showProgress;
        this.showOrder = showOrder;
        previousUpdates.stream().filter(BatchRun::isComplete).map(Update::index).forEach(completed::add);
        refresh = new AnimationTimer() {
            @Override
            public void handle(long now) {
                showPendingUpdates();
            }
        };
    }

    BatchRunControl control() {
        return control;
    }

    Task<Void> start(Work work) {
        refresh.start();
        return new Task<>() {
            @Override
            protected Void call() throws IOException, InterruptedException {
                work.run(pending::add, control);
                return null;
            }
        };
    }

    void finish() {
        refresh.stop();
        showPendingUpdates();
    }

    private void showPendingUpdates() {
        Update update;
        while ((update = pending.poll()) != null) {
            showRow.accept(update);
            if (update.step().isPresent()) {
                showProgress.accept(progress(update));
            } else if (isComplete(update)) {
                completed.add(update.index());
            }
        }
        var order = pendingOrder.getAndSet(null);
        if (order != null) {
            showOrder.accept(order);
        }
    }

    static boolean isComplete(Update update) {
        return switch (update.state()) {
            case PUBLISHED, REJECTED, CONFLICT, FAILED -> true;
            case RUNNING, INTERRUPTED, NOT_RUN -> false;
        };
    }

    private Progress progress(Update update) {
        var source = plan.entries().get(update.index()).source().getFileName().toString();
        return new Progress(messages.format("batch.progress", source, messages.phaseProgress(update),
                completed.size(), readyCount), update.progress());
    }
}
