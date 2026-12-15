// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.concurrent.FutureTask;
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
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.ExecutionTiming;
import cernunos.slimdeo.application.conversion.AttemptDetails;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.EncoderInvocation;
import cernunos.slimdeo.application.conversion.EncoderInvocation.Encoder;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.FileIdentity;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "slimdeo.ui.integration", matches = "true")
class AnalysisProgressUiTest {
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
                Duration.ofSeconds(12), ExecutionTiming.Activity.NO_RECENT_PROGRESS, Optional.empty(), true);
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
