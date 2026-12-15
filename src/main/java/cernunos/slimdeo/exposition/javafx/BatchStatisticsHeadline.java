// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import cernunos.slimdeo.application.batch.BatchOutcome.Summary;

/** Shared compact storage, recorded quality and availability indicators. */
final class BatchStatisticsHeadline extends GridPane {
    private final BatchSavingsMessages storage;
    private final BatchQualityMessages quality;
    private final Label savings = value("batch-savings-total");
    private final Label compliance = value("batch-quality-target-met");
    private final Label scores = value("batch-quality-vmaf");
    private final Label gain = detail();
    private final Label available = detail();
    private final Label scoreCoverage = detail();

    BatchStatisticsHeadline(Messages messages) {
        storage = new BatchSavingsMessages(messages);
        quality = new BatchQualityMessages(messages);
        setHgap(8);
        for (int index = 0; index < 3; index++) {
            var column = new ColumnConstraints();
            column.setPercentWidth(100.0 / 3);
            getColumnConstraints().add(column);
        }
        add(card(messages.text("batch.statistics.potential"), savings, gain), 0, 0);
        savings.setTooltip(new javafx.scene.control.Tooltip(messages.text("batch.statistics.scopeShort")));
        add(card(messages.text("batch.statistics.qualityHeadline"), compliance, available), 1, 0);
        add(card(messages.text("batch.statistics.recordedVmaf"), scores, scoreCoverage), 2, 0);
    }

    void show(Summary summary) {
        savings.setText(storage.amount(summary.savings()));
        gain.setText(summary.savings().measured() == 0 ? "" : storage.gainRate(summary.savings()));
        compliance.setText(quality.compliance(summary.quality()));
        available.setText(storage.count(summary.savings()));
        scores.setText(quality.recordedRange(summary.quality()));
        scoreCoverage.setText(quality.scoreCoverage(summary.quality()));
        accessible(savings, gain);
        accessible(compliance, available);
        accessible(scores, scoreCoverage);
        savings.getStyleClass().remove("batch-statistics-positive");
        if (summary.savings().measured() > 0) {
            savings.getStyleClass().add("batch-statistics-positive");
        }
    }

    private static void accessible(Label value, Label detail) {
        var card = (VBox) value.getParent();
        var heading = (Label) card.getChildren().getFirst();
        value.setAccessibleText(String.join(" · ", heading.getText(), value.getText(), detail.getText()));
    }

    private static VBox card(String title, Label value, Label detail) {
        var heading = detail();
        heading.setText(title);
        heading.getStyleClass().add("batch-statistics-heading");
        var box = new VBox(3, heading, value, detail);
        box.getStyleClass().add("batch-statistics-card");
        box.setMinWidth(0);
        return box;
    }

    private static Label value(String id) {
        var label = detail();
        label.setId(id);
        label.getStyleClass().add("batch-statistics-value");
        return label;
    }

    private static Label detail() {
        var label = new Label();
        label.setWrapText(true);
        label.setMinWidth(0);
        label.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        label.setMaxWidth(Double.MAX_VALUE);
        return label;
    }
}
