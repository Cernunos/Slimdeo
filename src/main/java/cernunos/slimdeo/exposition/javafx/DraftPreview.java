// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.Optional;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.concurrent.Task;
import javafx.util.Duration;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.BatchWorkspaceReport;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.batch.PlanAv1Batch.ImportResult;
import cernunos.slimdeo.exposition.javafx.DraftPreviewState.Analysis;
import cernunos.slimdeo.exposition.javafx.DraftPreviewState.AnalysisOutcome;
import cernunos.slimdeo.exposition.javafx.DraftPreviewState.Discovery;

/** Debounces edits and delivers updates only from the current draft. Methods are called on the JavaFX thread. */
final class DraftPreview {
    private final PauseTransition editDelay = new PauseTransition(Duration.millis(250));
    private final PlanAv1Batch planner;
    private final Messages messages;
    private final Runnable onStarted;
    private final Consumer<String> onProgress;
    private final Consumer<ImportResult> onFinished;
    private final Runnable onFailed;
    private final DraftPreviewState state = new DraftPreviewState();
    private Task<ImportResult> runningTask;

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
        var ticket = state.request(request, refreshInventory);
        stopDiscovery();
        editDelay.setOnFinished(event -> start(ticket));
        editDelay.playFromStart();
    }

    boolean isRunning() {
        return runningTask != null;
    }

    void discard() {
        state.discard();
        stopDiscovery();
    }

    Optional<ImportResult> current() {
        return state.current();
    }

    Optional<BatchWorkspaceReport> workspaceReport() {
        return state.workspaceReport();
    }

    boolean canApprove() {
        return state.canApprove();
    }

    Optional<ImportResult> approve() {
        return state.approve();
    }

    boolean canAnalyze() {
        return state.canAnalyze();
    }

    Optional<Analysis> beginAnalysis() {
        return state.beginAnalysis();
    }

    boolean isAnalyzing(Analysis ticket) {
        return state.isAnalyzing(ticket);
    }

    boolean cancelAnalysis() {
        return state.cancelAnalysis();
    }

    AnalysisOutcome finishAnalysis(Analysis ticket, Optional<BatchWorkspaceReport> report) {
        return state.finishAnalysis(ticket, report);
    }

    private void stopDiscovery() {
        editDelay.stop();
        editDelay.setOnFinished(null);
        var superseded = runningTask;
        runningTask = null;
        if (superseded != null) {
            superseded.cancel(true);
        }
    }

    private void start(Discovery ticket) {
        if (!state.start(ticket)) {
            return;
        }
        editDelay.setOnFinished(null);
        var task = new Task<ImportResult>() {
            @Override
            protected ImportResult call() throws InterruptedException {
                return planner.plan(ticket.request(), ticket.inventory(), progress ->
                        updateMessage(messages.format("batch.import.progress", progress.directoriesVisited(),
                                progress.filesVisited(), progress.videosFound())));
            }
        };
        task.messageProperty().addListener((property, previous, message) -> {
            if (state.isDiscovering(ticket) && !message.isBlank()) {
                onProgress.accept(message);
            }
        });
        task.setOnSucceeded(event -> {
            var result = task.getValue();
            if (state.complete(ticket, result)) {
                runningTask = null;
                onFinished.accept(result);
            }
        });
        task.setOnFailed(event -> {
            if (state.fail(ticket)) {
                runningTask = null;
                onFailed.run();
            }
        });
        runningTask = task;
        onStarted.run();
        Thread.ofPlatform().daemon().name("slimdeo-preview").start(task);
    }
}
