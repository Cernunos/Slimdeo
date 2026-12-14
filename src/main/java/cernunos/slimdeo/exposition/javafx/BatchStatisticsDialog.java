// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.math.BigDecimal;
import javafx.geometry.Pos;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import cernunos.slimdeo.application.batch.BatchSavings;
import cernunos.slimdeo.application.batch.BatchSavings.Summary;

/** Displays measured savings across all source profiles on the same percent scale. */
final class BatchStatisticsDialog {
    private BatchStatisticsDialog() {
    }

    static void show(Window owner, Messages messages, BatchSavings report) {
        var dialog = new Dialog<Void>();
        dialog.initOwner(owner);
        dialog.setTitle(messages.text("batch.savings.title"));
        dialog.setResizable(true);
        var pane = dialog.getDialogPane();
        pane.setId("batch-savings-dialog");
        pane.getStyleClass().add("slimdeo");
        pane.getStylesheets().add(BatchStatisticsDialog.class.getResource("/slimdeo.css").toExternalForm());
        pane.getButtonTypes().add(new ButtonType(messages.text("passage.close"), ButtonBar.ButtonData.CANCEL_CLOSE));
        pane.setPrefWidth(620);
        pane.setMinHeight(Region.USE_PREF_SIZE);

        var text = new BatchSavingsMessages(messages);
        var results = new VBox(8);
        if (report.overall().measured() > 0) {
            results.getChildren().add(scale(messages));
        }
        results.getChildren().add(row(messages.text("batch.savings.total"), report.overall(), text));
        for (var profile : report.profiles()) {
            results.getChildren().add(row(text.profile(profile), profile.summary(), text));
        }
        var scroll = new ScrollPane(results);
        scroll.setId("batch-savings-profile-list");
        scroll.setAccessibleText(messages.text("batch.savings.title"));
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setPrefHeight(465);
        VBox.setVgrow(scroll, Priority.ALWAYS);

        var content = new VBox(8, wrapped(messages.text("batch.savings.scope")), scroll);
        pane.setContent(content);
        dialog.setOnShown(event -> scroll.requestFocus());
        dialog.showAndWait();
    }

    private static HBox scale(Messages messages) {
        var spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        var scale = new HBox(wrapped(messages.observedGain(BigDecimal.ZERO)), spacer,
                wrapped(messages.observedGain(BigDecimal.valueOf(100))));
        scale.getStyleClass().add("batch-savings-scale");
        return scale;
    }

    private static VBox row(String profile, Summary summary, BatchSavingsMessages text) {
        var title = wrapped(profile);
        title.getStyleClass().add("detail-title");
        var amount = wrapped(text.gain(summary));
        amount.getStyleClass().add("batch-savings-highlight");
        var header = new FlowPane(16, 4, title, amount);
        var row = new VBox(5, header);
        row.getStyleClass().add("batch-savings-row");
        summary.savingsFraction().ifPresent(fraction -> row.getChildren().add(meter(fraction.doubleValue())));
        var measures = new FlowPane(14, 3, wrapped(text.count(summary)), wrapped(text.vmaf(summary)));
        addIfPresent(measures, text.sizes(summary));
        addIfPresent(measures, text.coverage(summary));
        row.getChildren().add(measures);
        return row;
    }

    private static void addIfPresent(FlowPane row, String message) {
        if (!message.isEmpty()) {
            row.getChildren().add(wrapped(message));
        }
    }

    private static StackPane meter(double fraction) {
        var fill = new Region();
        fill.getStyleClass().add("batch-savings-meter-fill");
        var bar = new StackPane(fill);
        bar.getStyleClass().add("batch-savings-meter");
        StackPane.setAlignment(fill, Pos.CENTER_LEFT);
        fill.maxWidthProperty().bind(bar.widthProperty().multiply(fraction));
        bar.setMouseTransparent(true);
        return bar;
    }

    private static Label wrapped(String value) {
        var label = new Label(value);
        label.setWrapText(true);
        return label;
    }
}
