// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.PixelFormat;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import cernunos.slimdeo.application.batch.BatchProcessingTime;
import cernunos.slimdeo.application.batch.BatchOutcome;
import cernunos.slimdeo.application.batch.BatchOutcome.Outcome;
import cernunos.slimdeo.application.batch.BatchOutcome.Profile;
import cernunos.slimdeo.application.batch.BatchOutcome.Summary;
import cernunos.slimdeo.application.batch.BatchQuality;
import cernunos.slimdeo.application.batch.BatchSavings;
import cernunos.slimdeo.application.batch.BatchSavings.Orientation;
import cernunos.slimdeo.application.batch.BatchSavings.ScoreRange;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises the actual JavaFX scene on a display; no media or personal files are necessary. */
@EnabledIfSystemProperty(named = "slimdeo.ui.integration", matches = "true")
class BatchStatisticsUiTest {
    @BeforeAll
    static void startToolkit() {
        Platform.startup(() -> Platform.setImplicitExit(false));
    }

    @AfterAll
    static void stopToolkit() {
        Platform.exit();
    }

    @Test
    void laysOutCommonScaleAndQualityInFrenchAndGerman() throws Exception {
        var task = new FutureTask<Void>(() -> {
            for (Locale locale : List.of(Locale.FRENCH, Locale.GERMAN)) {
                verify(locale);
            }
            return null;
        });
        Platform.runLater(task);
        task.get(45, TimeUnit.SECONDS);
    }

    private static void verify(Locale locale) throws Exception {
        var messages = new Messages(locale);
        var text = new BatchQualityMessages(messages);
        var report = report();
        var view = new BatchResults(messages);
        view.show(report);
        var window = new Stage();
        try {
            var main = scene(view.control(), 720, 260);
            window.setScene(main);
            window.show();
            main.getRoot().applyCss();
            main.getRoot().layout();
            assertEquals("9/9", ((Label) main.lookup("#batch-quality-target-met")).getText());
            assertEquals(text.recordedRange(report.overall().quality()), ((Label) main.lookup("#batch-quality-vmaf")).getText());
            assertTrue(main.lookup("#batch-savings-profiles").isVisible());
            assertTrue(main.lookup("#batch-quality-proof-coverage").isVisible());
            assertTrue(((Label) main.lookup("#batch-quality-proof-coverage")).getText().contains("9/9"));
            assertTrue(main.lookup("#batch-wall-time").isVisible());
            assertTrue(main.lookup("#batch-quality-target-met").getAccessibleText().contains("9/9"));
            writeScreenshot(main, locale.getLanguage() + "-main.png");
            assertTrue(view.control().prefHeight(720) <= 260, () -> "Main summary height: " + view.control().prefHeight(720)
                    + " children: " + view.control().getChildren().stream().map(node -> node.getClass().getSimpleName() + ":" + node.getBoundsInParent().getHeight()).toList());

            var content = BatchStatisticsDialog.content(messages, report);
            var scroll = new ScrollPane(content);
            scroll.setFitToWidth(true);
            var detail = scene(scroll, 1130, 800);
            window.setScene(detail);
            window.sizeToScene();
            detail.getRoot().applyCss();
            detail.getRoot().layout();
            var table = (BatchStatisticsTable) detail.lookup("#batch-statistics-table");
            assertEquals(4, table.getItems().size());
            assertEquals(messages.text("batch.savings.total"), table.getItems().getFirst().name());
            assertEquals("9/9", table.getColumns().getLast().getCellObservableValue(0).getValue());
            assertTrue(table.isFocusTraversable());
            table.requestFocus();
            table.getSelectionModel().select(1);
            table.getFocusModel().focus(1);
            table.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.DOWN, false, false, false, false));
            assertEquals(2, table.getSelectionModel().getSelectedIndex());
            table.getSelectionModel().clearSelection();
            assertTrue(detail.lookup("#batch-storage-chart").getBoundsInParent().getWidth() > 0);
            var bars = detail.getRoot().lookupAll(".batch-storage-bar");
            assertEquals(4, bars.size());
            var longest = (BatchStorageChart.StackedBar) bars.stream()
                    .max(java.util.Comparator.comparingDouble(bar -> ((BatchStorageChart.StackedBar) bar)
                            .getChildrenUnmodifiable().getFirst().getBoundsInParent().getWidth())).orElseThrow();
            var green = longest.getChildrenUnmodifiable().getFirst().getBoundsInParent().getWidth();
            var orange = longest.getChildrenUnmodifiable().get(1).getBoundsInParent().getWidth();
            assertEquals(longest.getWidth() * (94.44 / 380), green, 1.0);
            assertEquals(longest.getWidth() * (266.84 / 380), orange, 1.0);
            writeScreenshot(detail, locale.getLanguage() + "-detail.png");

            verifyNarrow(window, locale, messages, report);
            verifyPartial(window, locale, messages);
        } finally {
            window.close();
        }
    }

    private static void verifyNarrow(Stage window, Locale locale, Messages messages, BatchOutcome report) throws Exception {
        var content = BatchStatisticsDialog.content(messages, report);
        var scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        var narrow = scene(scroll, 700, 440);
        window.setScene(narrow);
        window.sizeToScene();
        narrow.getRoot().applyCss();
        narrow.getRoot().layout();
        assertEquals(700, narrow.getWidth(), 2);
        assertEquals(440, narrow.getHeight(), 2);
        assertTrue(content.getWidth() <= scroll.getViewportBounds().getWidth() + 2);
        assertTrue(content.getHeight() > scroll.getViewportBounds().getHeight());
        writeScreenshot(narrow, locale.getLanguage() + "-narrow.png");
    }

    private static Scene scene(javafx.scene.Parent root, double width, double height) {
        var scene = new Scene(root, width, height);
        root.getStyleClass().add("slimdeo");
        scene.getStylesheets().add(BatchStatisticsUiTest.class.getResource("/slimdeo.css").toExternalForm());
        return scene;
    }

    private static void writeScreenshot(Scene scene, String file) throws Exception {
        var image = scene.snapshot(null);
        int width = (int) image.getWidth();
        int height = (int) image.getHeight();
        var pixels = new int[width * height];
        image.getPixelReader().getPixels(0, 0, width, height, PixelFormat.getIntArgbInstance(), pixels, 0, width);
        var png = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        png.setRGB(0, 0, width, height, pixels, 0, width);
        var folder = Path.of("target", "batch-statistics-ui");
        Files.createDirectories(folder);
        ImageIO.write(png, "png", folder.resolve(file).toFile());
    }

    private static void verifyPartial(Stage window, Locale locale, Messages messages) throws Exception {
        var complete = report();
        var original = complete.overall();
        var summary = new Summary(Map.of(Outcome.SAVED, 9, Outcome.REPLACED, 1, Outcome.BLOCKED, 1, Outcome.INCOMPLETE, 1),
                new BatchSavings.Summary(12, 9, 9, original.savings().sourceBytes(), original.savings().mkvBytes(),
                        original.savings().vmaf()),
                new BatchQuality(10, List.of(95, 97), 9, 0, 1, 4, 9, original.quality().vmaf(),
                        9, 8, Optional.of(new BigDecimal("19.5")), 9,
                        Optional.of(new BigDecimal("91.2")), Optional.of(new BigDecimal("89.31"))),
                BigInteger.valueOf(40_000_000), 2);
        var partial = new BatchOutcome(summary, List.of(), new BatchProcessingTime(10, 9,
                Optional.of(Duration.ofSeconds(557))), Optional.empty());
        var view = new BatchResults(messages);
        view.show(partial);
        var main = scene(view.control(), 720, 300);
        window.setScene(main);
        window.sizeToScene();
        main.getRoot().applyCss();
        main.getRoot().layout();
        assertEquals("9/10", ((Label) main.lookup("#batch-quality-target-met")).getText());
        var proofCoverage = (Label) main.lookup("#batch-quality-proof-coverage");
        assertEquals(new BatchQualityMessages(messages).proofCoverage(summary.quality()), proofCoverage.getText());
        assertTrue(proofCoverage.getText().contains("6/10"));
        assertTrue(main.getRoot().lookupAll(".batch-outcome-replaced").size() >= 1);
        assertTrue(main.getRoot().lookupAll(".batch-outcome-blocked").size() >= 1);
        assertTrue(view.control().prefHeight(720) <= 300, "Mixed results must remain compact");
        var content = BatchStatisticsDialog.content(messages, partial);
        var scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        var detail = scene(scroll, 1130, 800);
        window.setScene(detail);
        window.sizeToScene();
        detail.getRoot().applyCss();
        detail.getRoot().layout();
        var bar = (BatchStorageChart.StackedBar) detail.lookup(".batch-storage-bar");
        assertTrue(bar.getChildrenUnmodifiable().get(2).getBoundsInParent().getWidth() > 0);
        assertTrue(bar.getAccessibleText().contains("40"));
        writeScreenshot(detail, locale.getLanguage() + "-partial.png");
        view.show(new BatchOutcome(new Summary(Map.of(), new BatchSavings.Summary(0, 0, 0, BigInteger.ZERO,
                BigInteger.ZERO, Optional.empty()), new BatchQuality(0, List.of(), 0, 0, 0, 0, 0, Optional.empty(),
                0, 0, Optional.empty(), 0, Optional.empty(), Optional.empty()), BigInteger.ZERO, 0),
                List.of(), new BatchProcessingTime(0, 0, Optional.empty()), Optional.empty()));
        assertEquals(messages.text("analysis.unavailable"), ((Label) main.lookup("#batch-savings-total")).getText());
        assertEquals(messages.text("analysis.unavailable"), ((Label) main.lookup("#batch-quality-target-met")).getText());
    }

    private static BatchOutcome report() {
        var overall = summary(9, 361_280_000, 94_440_000, "95.04", "98.96");
        var profiles = List.of(new Profile(Optional.of("hevc"), Orientation.LANDSCAPE,
                        summary(3, 325_184_000, 79_657_000, "95.04", "96.48")),
                new Profile(Optional.of("hevc"), Orientation.PORTRAIT,
                        summary(4, 30_522_000, 11_275_000, "95.37", "96.55")),
                new Profile(Optional.of("h264"), Orientation.PORTRAIT,
                        summary(2, 5_574_000, 3_508_000, "97.75", "98.96")));
        return new BatchOutcome(overall, profiles, new BatchProcessingTime(9, 9,
                Optional.of(Duration.ofMillis(557_363))), Optional.empty());
    }

    private static Summary summary(int count, long source, long output, String min, String max) {
        var range = Optional.of(new ScoreRange(new BigDecimal(min), new BigDecimal(max)));
        return new Summary(Map.of(Outcome.SAVED, count), new BatchSavings.Summary(count, count, count,
                BigInteger.valueOf(source), BigInteger.valueOf(output), range),
                new BatchQuality(count, List.of(95), count, 0, 0, 0, count, range, 0, 0, Optional.empty(),
                        0, Optional.empty(), Optional.empty()), BigInteger.ZERO, 0);
    }
}
