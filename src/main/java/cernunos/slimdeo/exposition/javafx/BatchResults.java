// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.Locale;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import cernunos.slimdeo.application.batch.BatchProcessingTime;
import cernunos.slimdeo.application.batch.BatchOutcome;
import cernunos.slimdeo.application.batch.BatchOutcome.Outcome;

/** The shared batch outcomes and savings summary. */
final class BatchResults {
    private final Messages messages;
    private final BatchSavingsMessages savingsMessages;
    private final Label title = new Label();
    private final Button profiles = new Button();
    private final Label savings = new Label();
    private final Label scope = new Label();
    private final Label coverage = new Label();
    private final Label processingTime = new Label();
    private final GridPane bar = new GridPane();
    private final FlowPane legend = new FlowPane(16, 5);
    private final VBox panel = new VBox(7, new FlowPane(12, 4, title, profiles), savings, scope, coverage, processingTime, bar, legend);

    BatchResults(Messages messages) {
        this.messages = messages;
        savingsMessages = new BatchSavingsMessages(messages);
        panel.setId("batch-results");
        panel.getStyleClass().add("batch-results");
        title.getStyleClass().add("detail-title");
        profiles.setId("batch-savings-profiles");
        profiles.setText(messages.text("batch.savings.profiles"));
        profiles.managedProperty().bind(profiles.visibleProperty());
        savings.setId("batch-savings-total");
        savings.getStyleClass().add("batch-savings-highlight");
        optionalLine(savings);
        optionalLine(scope);
        optionalLine(coverage);
        processingTime.setId("batch-processing-time");
        optionalLine(processingTime);
        bar.setId("batch-results-chart");
        bar.setMinHeight(Region.USE_PREF_SIZE);
        bar.getStyleClass().add("batch-results-chart");
    }

    VBox control() {
        return panel;
    }

    void show(BatchOutcome report) {
        title.setText(messages.format("batch.results.title", report.total()));
        showSavings(report);
        showProcessingTime(report.processingTime());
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

    private void showSavings(BatchOutcome report) {
        var summary = report.savings().overall();
        savings.setText(summary.available() == 0 ? "" : savingsMessages.gain(summary));
        scope.setText(summary.measured() == 0 ? "" : messages.text("batch.savings.scope"));
        coverage.setText(summary.measured() == 0 ? "" : savingsMessages.coverage(summary));
        profiles.setVisible(!report.savings().profiles().isEmpty());
        profiles.setOnAction(event -> {
            BatchStatisticsDialog.show(profiles.getScene().getWindow(), messages, report.savings());
            profiles.requestFocus();
        });
    }

    private void showProcessingTime(BatchProcessingTime timing) {
        processingTime.setText(timing.elapsed().map(messages::formatDuration).map(elapsed ->
                timing.measured() == timing.completed() ? messages.format("batch.timing.total", elapsed)
                        : messages.format("batch.timing.partial", elapsed, timing.measured(), timing.completed()))
                .orElseGet(() -> timing.completed() == 0 ? "" : messages.text("batch.timing.unavailable")));
    }

    private static void optionalLine(Label label) {
        label.setWrapText(true);
        label.visibleProperty().bind(label.textProperty().isNotEmpty());
        label.managedProperty().bind(label.visibleProperty());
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
