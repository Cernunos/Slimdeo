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
import cernunos.slimdeo.application.batch.BatchOutcome;
import cernunos.slimdeo.application.batch.BatchOutcome.Outcome;

/** The shared batch outcomes and savings summary. */
final class BatchResults {
    private final Messages messages;
    private final BatchSavingsMessages savingsMessages;
    private final Label title = new Label();
    private final Button profiles = new Button();
    private final BatchStatisticsHeadline headline;
    private final BatchQualityMessages qualityMessages;
    private final Label coverage = new Label();
    private final Label processingTime = new Label();
    private final Label wallTime = new Label();
    private final Label proof = new Label();
    private final Label targetExceptions = new Label();
    private final GridPane bar = new GridPane();
    private final FlowPane legend = new FlowPane(16, 5);
    private final VBox panel;

    BatchResults(Messages messages) {
        this.messages = messages;
        savingsMessages = new BatchSavingsMessages(messages);
        qualityMessages = new BatchQualityMessages(messages);
        headline = new BatchStatisticsHeadline(messages);
        panel = new VBox(5, new FlowPane(12, 4, title, profiles), headline,
                new FlowPane(12, 3, coverage, proof, targetExceptions),
                new FlowPane(12, 3, processingTime, wallTime), bar, legend);
        panel.setId("batch-results");
        panel.getStyleClass().add("batch-results");
        title.getStyleClass().add("detail-title");
        profiles.setId("batch-savings-profiles");
        profiles.setText(messages.text("batch.savings.profiles"));
        profiles.managedProperty().bind(profiles.visibleProperty());
        optionalLine(coverage);
        processingTime.setId("batch-processing-time");
        optionalLine(processingTime);
        optionalLine(wallTime);
        optionalLine(proof);
        optionalLine(targetExceptions);
        for (var label : java.util.List.of(coverage, proof, targetExceptions, processingTime, wallTime)) {
            label.maxWidthProperty().bind(javafx.beans.binding.Bindings.max(0, panel.widthProperty().subtract(26)));
        }
        proof.setId("batch-quality-proof-coverage");
        wallTime.setId("batch-wall-time");
        profiles.setAccessibleText(profiles.getText());
        bar.setId("batch-results-chart");
        bar.setMinHeight(Region.USE_PREF_SIZE);
        bar.getStyleClass().add("batch-results-chart");
        bar.managedProperty().bind(bar.visibleProperty());
        legend.managedProperty().bind(legend.visibleProperty());
    }

    VBox control() {
        return panel;
    }

    void show(BatchOutcome report) {
        title.setText(messages.format("batch.results.title", report.total()));
        showSavings(report);
        processingTime.setText(qualityMessages.processingTime(report.processingTime()));
        wallTime.setText(qualityMessages.wallTime(report));
        bar.getChildren().clear();
        bar.getColumnConstraints().clear();
        legend.getChildren().clear();
        boolean showStatus = report.total() > 0 && report.count(Outcome.SAVED) != report.total();
        bar.setVisible(showStatus);
        legend.setVisible(showStatus);
        if (!showStatus) {
            return;
        }
        for (Outcome outcome : Outcome.values()) {
            int count = report.count(outcome);
            if (count > 0) {
                addOutcome(outcome, count, 100.0 * count / report.total());
            }
        }
    }

    private void showSavings(BatchOutcome report) {
        var summary = report.overall();
        headline.show(summary);
        coverage.setText(savingsMessages.sizeCoverage(summary.savings()));
        proof.setText(qualityMessages.proofCoverage(summary.quality()));
        targetExceptions.setText(qualityMessages.targetExceptions(summary.quality()));
        profiles.setVisible(!report.profiles().isEmpty());
        profiles.setOnAction(event -> {
            BatchStatisticsDialog.show(profiles.getScene().getWindow(), messages, report);
            profiles.requestFocus();
        });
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
