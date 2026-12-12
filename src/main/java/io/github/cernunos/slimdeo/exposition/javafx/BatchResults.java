// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.util.Locale;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import io.github.cernunos.slimdeo.exposition.javafx.BatchReport.Outcome;

/** A proportional outcome bar with a readable count beside each color. */
final class BatchResults {
    private final Messages messages;
    private final Label title = new Label();
    private final Label savings = new Label();
    private final GridPane bar = new GridPane();
    private final FlowPane legend = new FlowPane(16, 5);
    private final VBox panel = new VBox(7, title, savings, bar, legend);

    BatchResults(Messages messages) {
        this.messages = messages;
        panel.setId("batch-results");
        panel.getStyleClass().add("batch-results");
        title.getStyleClass().add("detail-title");
        savings.setWrapText(true);
        savings.visibleProperty().bind(savings.textProperty().isNotEmpty());
        savings.managedProperty().bind(savings.visibleProperty());
        bar.setId("batch-results-chart");
        bar.setMinHeight(Region.USE_PREF_SIZE);
        bar.getStyleClass().add("batch-results-chart");
    }

    VBox control() {
        return panel;
    }

    void show(BatchReport report) {
        title.setText(messages.format("batch.results.title", report.total()));
        savings.setText(messages.batchSavings(report));
        bar.getChildren().clear();
        bar.getColumnConstraints().clear();
        legend.getChildren().clear();
        for (Outcome outcome : Outcome.values()) {
            int count = report.count(outcome);
            if (count > 0) {
                addOutcome(outcome, count, 100.0 * count / report.total());
            }
        }
    }

    private void addOutcome(Outcome outcome, int count, double percent) {
        var column = new ColumnConstraints();
        column.setPercentWidth(percent);
        var segment = new Region();
        segment.getStyleClass().addAll("batch-results-segment", outcomeStyle(outcome));
        bar.add(segment, bar.getColumnConstraints().size(), 0);
        bar.getColumnConstraints().add(column);

        var swatch = new Region();
        swatch.getStyleClass().addAll("batch-results-swatch", outcomeStyle(outcome));
        var label = new Label(messages.format("batch.results.outcome." + outcome.name(), count));
        var item = new HBox(6, swatch, label);
        item.setAlignment(Pos.CENTER_LEFT);
        legend.getChildren().add(item);
    }

    private static String outcomeStyle(Outcome outcome) {
        return "batch-outcome-" + outcome.name().toLowerCase(Locale.ROOT);
    }
}
