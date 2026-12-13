// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.util.Optional;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.concurrent.Task;
import javafx.util.Duration;
import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;
import io.github.cernunos.slimdeo.application.PlanAv1Batch.DraftInventory;
import io.github.cernunos.slimdeo.application.PlanAv1Batch.ImportResult;

/** Debounces edits and delivers updates only from the current draft. Methods are called on the JavaFX thread. */
final class DraftPreview {
    private final PauseTransition editDelay = new PauseTransition(Duration.millis(250));
    private final PlanAv1Batch planner;
    private final Messages messages;
    private final Runnable onStarted;
    private final Consumer<String> onProgress;
    private final Consumer<ImportResult> onFinished;
    private final Runnable onFailed;
    private Task<ImportResult> runningTask;
    private Optional<DraftInventory> inventory = Optional.empty();

    DraftPreview(PlanAv1Batch planner, Messages messages, Runnable onStarted, Consumer<String> onProgress,
                 Consumer<ImportResult> onFinished, Runnable onFailed) {
        this.planner = planner;
        this.messages = messages;
        this.onStarted = onStarted;
        this.onProgress = onProgress;
        this.onFinished = onFinished;
        this.onFailed = onFailed;
    }

    void schedule(BatchRequest request, boolean refreshInventory) {
        cancel();
        if (refreshInventory) {
            inventory = Optional.empty();
        }
        editDelay.setOnFinished(event -> start(request));
        editDelay.playFromStart();
    }

    boolean isRunning() {
        return runningTask != null;
    }

    void cancel() {
        editDelay.stop();
        editDelay.setOnFinished(null);
        var superseded = runningTask;
        runningTask = null;
        if (superseded != null) {
            superseded.cancel(true);
        }
    }

    void discard() {
        cancel();
        inventory = Optional.empty();
    }

    private void start(BatchRequest request) {
        editDelay.setOnFinished(null);
        var previousInventory = inventory;
        var task = new Task<ImportResult>() {
            @Override
            protected ImportResult call() throws InterruptedException {
                return planner.plan(request, previousInventory, progress ->
                        updateMessage(messages.format("batch.import.progress", progress.directoriesVisited(),
                                progress.filesVisited(), progress.videosFound())));
            }
        };
        task.messageProperty().addListener((property, previous, message) -> {
            if (runningTask == task && !message.isBlank()) {
                onProgress.accept(message);
            }
        });
        task.setOnSucceeded(event -> {
            if (runningTask == task) {
                runningTask = null;
                var result = task.getValue();
                inventory = Optional.of(result.inventory());
                onFinished.accept(result);
            }
        });
        task.setOnFailed(event -> {
            if (runningTask == task) {
                runningTask = null;
                onFailed.run();
            }
        });
        runningTask = task;
        onStarted.run();
        Thread.ofPlatform().daemon().name("slimdeo-preview").start(task);
    }
}
