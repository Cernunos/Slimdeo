// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import cernunos.slimdeo.application.batch.BatchOutcome;

/** Detailed storage and recorded quality from the same immutable snapshot as the main summary. */
final class BatchStatisticsDialog {
    private BatchStatisticsDialog() {
    }

    static void show(Window owner, Messages messages, BatchOutcome report) {
        var dialog = new Dialog<Void>();
        dialog.initOwner(owner);
        dialog.setTitle(messages.text("batch.savings.title"));
        dialog.setResizable(true);
        var pane = dialog.getDialogPane();
        pane.setId("batch-savings-dialog");
        pane.getStyleClass().add("slimdeo");
        pane.getStylesheets().add(BatchStatisticsDialog.class.getResource("/slimdeo.css").toExternalForm());
        pane.getButtonTypes().add(new ButtonType(messages.text("passage.close"), ButtonBar.ButtonData.CANCEL_CLOSE));
        var bounds = javafx.stage.Screen.getScreensForRectangle(owner.getX(), owner.getY(), owner.getWidth(), owner.getHeight())
                .stream().findFirst().orElseGet(javafx.stage.Screen::getPrimary).getVisualBounds();
        pane.setPrefWidth(Math.min(1130, bounds.getWidth() - 70));
        pane.setPrefHeight(Math.min(790, bounds.getHeight() - 100));
        pane.setMinWidth(560);
        pane.setMinHeight(340);
        var scroll = new ScrollPane(content(messages, report));
        scroll.setId("batch-savings-profile-list");
        scroll.setAccessibleText(messages.text("batch.savings.title"));
        scroll.setFitToWidth(true);
        scroll.setPannable(true);
        pane.setContent(scroll);
        dialog.setOnShown(event -> scroll.requestFocus());
        dialog.showAndWait();
    }

    static VBox content(Messages messages, BatchOutcome report) {
        var storage = new BatchSavingsMessages(messages);
        var quality = new BatchQualityMessages(messages);
        var overall = report.overall();
        var rows = BatchStatisticsRow.from(report, messages, storage);
        var headline = new BatchStatisticsHeadline(messages);
        headline.show(overall);
        var content = new VBox(10, headline,
                caption(quality.processingTime(report.processingTime()) + " · " + quality.wallTime(report)),
                caption(messages.text("batch.statistics.scopeShort")),
                new BatchStorageChart(rows, messages, storage),
                BatchStorageChart.label(messages.text("batch.statistics.details"), "batch-statistics-section"),
                new BatchStatisticsTable(rows, messages, storage, quality),
                caption(storage.sizeCoverage(overall.savings())), caption(storage.retainedCoverage(overall)),
                caption(quality.proofCoverage(overall.quality())), caption(quality.targetExceptions(overall.quality())),
                caption(quality.chroma(overall.quality())), caption(quality.passages(overall.quality())),
                caption(messages.text("batch.statistics.qualityNote")));
        content.getStyleClass().add("batch-statistics-content");
        content.setMinWidth(560); // horizontal scrolling is retained on genuinely smaller windows
        return content;
    }

    private static javafx.scene.control.Label caption(String value) {
        var label = BatchStorageChart.label(value, "batch-statistics-caption");
        label.setVisible(!value.isEmpty());
        label.setManaged(label.isVisible());
        return label;
    }
}
