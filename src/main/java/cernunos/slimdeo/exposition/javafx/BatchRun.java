// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.HashSet;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javafx.animation.AnimationTimer;
import javafx.concurrent.Task;
import cernunos.slimdeo.application.batch.BatchRunControl;
import cernunos.slimdeo.application.batch.RunPreparation;
import cernunos.slimdeo.application.batch.DiscoveryProgress;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.domain.batch.BatchPlan;

/** Delivers the latest row snapshots to JavaFX on each pulse. */
final class BatchRun {
    @FunctionalInterface
    interface Work {
        void run(Consumer<Update> updates, BatchRunControl control) throws Exception;
    }

    record Progress(String text, OptionalDouble fraction) {
    }

    private final BatchPlan plan;
    private final long readyCount;
    private final Messages messages;
    private final Consumer<Update> showRow;
    private final Consumer<Progress> showProgress;
    private final Consumer<List<Integer>> showOrder;
    private final PendingBatchUpdates pending = new PendingBatchUpdates();
    private final AtomicReference<List<Integer>> pendingOrder = new AtomicReference<>();
    private final AtomicReference<RunPreparation> pendingPreparation = new AtomicReference<>();
    private final BatchRunControl control = new BatchRunControl(pendingOrder::set, pendingPreparation::set);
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
                control.heartbeat();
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
            protected Void call() throws Exception {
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
        var preparation = pendingPreparation.getAndSet(null);
        if (preparation != null) {
            showProgress.accept(preparationProgress(messages, preparation));
        }
        for (Update update : pending.drain()) {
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

    static Progress preparationProgress(Messages messages, RunPreparation preparation) {
        String label = messages.text("batch.preparation." + preparation.phase().name());
        String phase = preparation.read().map(read -> label + " · " + FingerprintText.describe(messages, read))
                .orElseGet(() -> preparation.discovery().map(progress -> label + " · " + discoveryText(messages, progress))
                        .orElse(label));
        return new Progress(ExecutionTimingText.describePreparation(messages, phase, preparation.timing()), preparation.fraction());
    }

    private static String discoveryText(Messages messages, DiscoveryProgress progress) {
        return switch (progress) {
            case DiscoveryProgress.Scan scan -> messages.format("batch.import.progress", scan.counts().directoriesVisited(),
                    scan.counts().filesVisited(), scan.counts().videosFound());
            case DiscoveryProgress.Count count -> messages.format("batch.import.count", count.completed(), count.total());
        };
    }

    private Progress progress(Update update) {
        var source = plan.entries().get(update.index()).source().getFileName().toString();
        String phase = messages.phaseProgress(update);
        String label = messages.format("batch.progress", source, phase, completed.size(), readyCount);
        return new Progress(ExecutionTimingText.describe(messages, label, update.timing()), update.progress());
    }
}
