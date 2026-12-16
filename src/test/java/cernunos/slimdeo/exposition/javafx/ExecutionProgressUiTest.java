// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.concurrent.FutureTask;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.application.Platform;
import javafx.scene.AccessibleAttribute;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.VBox;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import cernunos.slimdeo.application.batch.AnalysisObservations.Snapshot;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.batch.VideoContentProbe;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.ExecutionTiming;
import cernunos.slimdeo.application.batch.RunPreparation;
import cernunos.slimdeo.application.batch.PreparationDiagnostics;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Status;
import cernunos.slimdeo.infrastructure.files.LocalPreparationDiagnostics;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.conversion.AttemptDetails;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.EncoderInvocation;
import cernunos.slimdeo.application.conversion.EncoderInvocation.Encoder;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.FileIdentity;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "slimdeo.ui.integration", matches = "true")
class ExecutionProgressUiTest {
    @BeforeAll
    static void startToolkit() { Platform.startup(() -> Platform.setImplicitExit(false)); }
    @AfterAll
    static void stopToolkit() { Platform.exit(); }

    @Test
    void showsTheActualProgressFeedbackAtMinimumWidthInFrenchAndGerman() throws Exception {
        var task = new FutureTask<Void>(() -> {
            for (Locale locale : List.of(Locale.FRENCH, Locale.GERMAN)) {
                verify(locale);
            }
            return null;
        });
        Platform.runLater(task);
        task.get(30, TimeUnit.SECONDS);
    }

    @Test
    void startupReadProgressIsAccessibleAndStopsOnFailureInFrenchAndGerman(@TempDir Path state) throws Exception {
        for (Locale locale : List.of(Locale.FRENCH, Locale.GERMAN)) {
            var diagnostics = new PreparationDiagnostics(new LocalPreparationDiagnostics(Optional.of(state.resolve(locale.getLanguage()))));
            var rendered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var finished = new java.util.concurrent.CompletableFuture<Void>();
            var verified = new java.util.concurrent.CompletableFuture<Void>();
            var setup = new FutureTask<Void>(() -> {
                var messages = new Messages(locale);
                var feedback = new BatchFeedback();
                var progress = new ProgressBar();
                progress.setMaxWidth(Double.MAX_VALUE);
                var window = new Stage();
                var content = new VBox(6, progress, feedback.controls(window, messages, Optional::empty));
                window.setScene(new Scene(content, 720, 180));
                window.show();
                var label = (Label) content.lookup("#batch-feedback");
                var run = new RestoreRun(messages, feedback, progress, diagnostics);
                var phase = new RunPreparation(RunPreparation.Phase.RECOVER_QUEUE,
                        Optional.of(new ReadProgress(25, 100, Duration.ofSeconds(1), ReadProgress.Purpose.OUTPUT)),
                        Optional.empty());
                label.textProperty().addListener((property, previous, next) -> {
                    if (next.contains(FingerprintText.describe(messages, phase.read().orElseThrow()))) {
                        Platform.runLater(() -> {
                            try {
                                content.applyCss();
                                content.layout();
                                assertEquals(label.getText(), label.queryAccessibleAttribute(AccessibleAttribute.TEXT));
                                assertEquals(messages.text("batch.restoring"), progress.getAccessibleText());
                                assertEquals(0.25, progress.getProgress());
                                assertTrue(label.getWidth() <= 720 && label.getBoundsInParent().getMaxY() <= 180);
                                verified.complete(null);
                            } catch (Throwable failure) {
                                verified.completeExceptionally(failure);
                            } finally {
                                rendered.countDown();
                            }
                        });
                    }
                });
                var task = run.start(observations -> {
                    observations.accept(phase);
                    if (!release.await(20, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Test did not release restore");
                    }
                    throw new java.io.IOException("Synthetic restore failure");
                });
                progress.setAccessibleText(run.accessibleText(false));
                assertTrue(run.visibleWhile(false));
                task.setOnFailed(event -> {
                    run.finish(Status.FAILED);
                    progress.setVisible(run.visibleWhile(false));
                    progress.setManaged(progress.isVisible());
                    try {
                        assertFalse(progress.isVisible());
                        assertInstanceOf(java.io.IOException.class, task.getException());
                        finished.complete(null);
                    } catch (Throwable failure) {
                        finished.completeExceptionally(failure);
                    } finally {
                        window.close();
                    }
                });
                task.setOnSucceeded(event -> {
                    run.finish(Status.COMPLETE);
                    window.close();
                    finished.completeExceptionally(new AssertionError("Expected failed restore"));
                });
                Thread.ofPlatform().daemon().start(task);
                return null;
            });
            Platform.runLater(setup);
            try {
                setup.get(10, TimeUnit.SECONDS);
                assertTrue(rendered.await(10, TimeUnit.SECONDS), "Expected actual digest feedback on a JavaFX pulse");
                verified.get(10, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
            finished.get(10, TimeUnit.SECONDS);
            diagnostics.close();
            assertTrue(Files.readString(state.resolve(locale.getLanguage()).resolve("restore-checkpoint.json")).contains("FAILED"));
        }
    }

    @Test
    void blockedDiscoveryCanBeCancelledWithKeyboardWithoutApprovingObsoleteResults(@TempDir Path root) throws Exception {
        Path input = Files.createFile(root.resolve("video.mp4"));
        for (Locale locale : List.of(Locale.FRENCH, Locale.GERMAN)) {
            var entered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var diagnostics = new PreparationDiagnostics(new LocalPreparationDiagnostics(Optional.of(input.getParent().resolve("state-" + locale.getLanguage()))));
            var interrupted = new CountDownLatch(1);
            var rendered = new java.util.concurrent.CompletableFuture<Void>();
            var completed = new java.util.concurrent.CompletableFuture<Void>();
            var planner = new PlanAv1Batch(new LocalBatchFiles(), path -> {
                entered.countDown();
                try {
                    if (!release.await(20, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Test did not release probe");
                    }
                } catch (InterruptedException stopped) {
                    interrupted.countDown();
                    throw stopped;
                }
                return new VideoContentProbe.Observation(VideoContentProbe.Result.VIDEO, true);
            });
            var request = new BatchRequest(List.of(input), List.of(), Optional.empty(), false, "-av1");
            var setup = new FutureTask<Void>(() -> {
                var messages = new Messages(locale);
                var feedback = new BatchFeedback();
                var progress = new ProgressBar();
                progress.setAccessibleText(messages.text("batch.import.accessible"));
                progress.setMaxWidth(Double.MAX_VALUE);
                var cancel = new Button(messages.text("batch.import.cancel"));
                var window = new Stage();
                var content = new VBox(6, progress, feedback.controls(window, messages, Optional::empty), cancel);
                window.setScene(new Scene(content, 720, 180));
                window.show();
                var preview = new DraftPreview(planner, messages, () -> progress.setProgress(-1),
                        update -> feedback.showProgress(progress, update), result -> {
                            try {
                                assertEquals(1, result.plan().readyCount());
                                completed.complete(null);
                            } catch (Throwable failure) {
                                completed.completeExceptionally(failure);
                            } finally {
                                window.close();
                            }
                        }, () -> completed.completeExceptionally(new AssertionError("Unexpected failed draft")), diagnostics);
                cancel.setOnAction(event -> {
                    preview.discard();
                    feedback.setText(messages.text("batch.import.cancelled"));
                });
                var label = (Label) content.lookup("#batch-feedback");
                var checked = new AtomicBoolean();
                label.textProperty().addListener((property, previous, next) -> {
                    if (next.contains(messages.format("batch.import.count", 0, 1)) && checked.compareAndSet(false, true)) {
                        Platform.runLater(() -> {
                            try {
                                content.applyCss();
                                content.layout();
                                assertEquals(label.getText(), label.queryAccessibleAttribute(AccessibleAttribute.TEXT));
                                assertEquals(messages.text("batch.import.accessible"), progress.getAccessibleText());
                                assertEquals(0, progress.getProgress());
                                assertTrue(cancel.getBoundsInParent().getMaxY() <= 180);
                                assertFalse(preview.canApprove());
                                cancel.requestFocus();
                                assertEquals(cancel, window.getScene().getFocusOwner());
                                cancel.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, " ", " ", KeyCode.SPACE, false, false, false, false));
                                cancel.fireEvent(new KeyEvent(KeyEvent.KEY_RELEASED, " ", " ", KeyCode.SPACE, false, false, false, false));
                                assertFalse(preview.isRunning());
                                assertFalse(preview.canApprove());
                                assertEquals(messages.text("batch.import.cancelled"), label.getText());
                                preview.schedule(request, true);
                                rendered.complete(null);
                            } catch (Throwable failure) {
                                rendered.completeExceptionally(failure);
                                window.close();
                            }
                        });
                    }
                });
                preview.schedule(request.withContentSearch(true), true);
                return null;
            });
            Platform.runLater(setup);
            try {
                setup.get(10, TimeUnit.SECONDS);
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                rendered.get(10, TimeUnit.SECONDS);
                assertTrue(interrupted.await(10, TimeUnit.SECONDS), "Cancelled probe must be interrupted");
                completed.get(10, TimeUnit.SECONDS);
                diagnostics.close();
                assertTrue(Files.readString(input.getParent().resolve("state-" + locale.getLanguage()).resolve("discovery-checkpoint.json")).contains("COMPLETE"));
            } finally {
                release.countDown();
            }
        }
    }

    private static void verify(Locale locale) {
        var messages = new Messages(locale);
        var feedback = new BatchFeedback();
        var progress = new ProgressBar();
        progress.setAccessibleText(messages.text("batch.progress.accessible"));
        progress.setMaxWidth(Double.MAX_VALUE);
        var cancel = new Button(messages.text("analysis.cancel"));
        var cancelled = new AtomicBoolean();
        cancel.setOnAction(event -> cancelled.set(true));
        var window = new Stage();
        try {
            var content = new VBox(6, progress, feedback.controls(window, messages, Optional::empty), cancel);
            window.setScene(new Scene(content, 720, 180));
            window.show();
            var label = (Label) content.lookup("#batch-feedback");
            var presentation = AnalysisRun.describe(plan(), messages, snapshot());
            feedback.setText(presentation.text());
            progress.setProgress(presentation.fraction().orElse(ProgressBar.INDETERMINATE_PROGRESS));
            content.applyCss();
            content.layout();
            assertTrue(label.getText().contains("libsvtav1"));
            assertTrue(label.getText().contains(messages.format("batch.progress.noRecent", "0:00:12")));
            assertTrue(label.getText().contains(messages.text("batch.progress.pendingNative")));
            assertEquals(label.getText(), label.queryAccessibleAttribute(AccessibleAttribute.TEXT));
            assertEquals(ProgressBar.INDETERMINATE_PROGRESS, progress.getProgress());
            assertTrue(label.getWidth() <= 720 && cancel.getBoundsInParent().getMaxY() <= 180,
                    "Wrapped feedback must leave the stop button visible");
            cancel.requestFocus();
            assertEquals(cancel, window.getScene().getFocusOwner());
            cancel.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, " ", " ", KeyCode.SPACE, false, false, false, false));
            cancel.fireEvent(new KeyEvent(KeyEvent.KEY_RELEASED, " ", " ", KeyCode.SPACE, false, false, false, false));
            assertTrue(cancelled.get());
        } finally {
            window.close();
        }
    }

    private static Snapshot snapshot() {
        var details = new AttemptDetails(5, Optional.of(new EncoderInvocation(Encoder.SVT_AV1, OptionalInt.of(32))));
        var timing = new ExecutionTiming(Duration.ofSeconds(18), Duration.ofSeconds(15), Duration.ofSeconds(12),
                Duration.ofSeconds(12), ExecutionTiming.Activity.NO_RECENT_PROGRESS, Optional.empty(), true,
                Optional.of(new cernunos.slimdeo.application.execution.WorkerWait.Pending(
                        cernunos.slimdeo.application.execution.WorkerWait.Kind.NATIVE_PROCESS, Duration.ofSeconds(12))));
        var row = new Update(0, State.RUNNING, Optional.of(ConversionStage.SAMPLING), Optional.empty(), Optional.empty(),
                OptionalDouble.empty(), OptionalInt.of(2), Optional.empty(), Optional.empty(), Optional.of(details), Optional.of(timing));
        return new Snapshot(0, 1, Optional.of(row), Optional.empty());
    }

    private static BatchPlan plan() {
        var source = Path.of("synthetic-long-clip-name-for-layout-and-accessibility.mp4").toAbsolutePath();
        var identity = new FileIdentity(source, Optional.empty(), 100, Instant.EPOCH, Instant.EPOCH);
        var entry = new BatchPlan.Entry(source, Optional.of(identity), Optional.of(source.getParent()),
                Optional.of(source.resolveSibling("output.mkv")), Optional.empty());
        return new BatchPlan(List.of(entry));
    }
}
