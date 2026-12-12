// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import io.github.cernunos.slimdeo.application.AttemptHistory.RecipeGroup;
import io.github.cernunos.slimdeo.application.AttemptHistory.Report;
import io.github.cernunos.slimdeo.application.AttemptHistory.Snapshot;
import io.github.cernunos.slimdeo.application.AttemptHistory.Summary;

/** Displays local observations without changing the saved batch or its settings. */
final class ObservedSettingsDialog {
    private final Stage owner;
    private final Messages messages;

    ObservedSettingsDialog(Stage owner, Messages messages) {
        this.owner = owner;
        this.messages = messages;
    }

    void show(List<Integer> targets, int selectedTarget, Callable<Snapshot> readHistory) {
        var dialog = new Dialog<Void>();
        dialog.initOwner(owner);
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.setTitle(messages.text("history.title"));
        dialog.setResizable(true);

        var target = new ChoiceBox<Integer>();
        target.setId("history-target");
        target.getItems().setAll(targets);
        target.setValue(selectedTarget);
        target.setDisable(true);
        var targetLabel = new Label(messages.text("conversion.target"));
        targetLabel.setLabelFor(target);
        var targetRow = new HBox(8, targetLabel, target);
        targetRow.setAlignment(Pos.CENTER_LEFT);

        var progress = new ProgressIndicator();
        progress.setPrefSize(19, 19);
        progress.setMaxSize(19, 19);
        progress.managedProperty().bind(progress.visibleProperty());
        var status = wrappedLabel(messages.text("history.loading"));
        status.setId("history-status");
        HBox.setHgrow(status, Priority.ALWAYS);
        var feedback = new HBox(8, progress, status);
        feedback.setAlignment(Pos.CENTER_LEFT);
        feedback.visibleProperty().bind(status.textProperty().isNotEmpty());
        feedback.managedProperty().bind(feedback.visibleProperty());

        var table = observationsTable();
        var scope = wrappedLabel(messages.text("history.scope"));
        for (var control : List.of(targetRow, scope)) {
            control.visibleProperty().bind(table.visibleProperty());
            control.managedProperty().bind(control.visibleProperty());
        }
        var details = wrappedLabel("");
        details.setId("history-details");
        details.getStyleClass().add("saved-batch");
        details.visibleProperty().bind(details.textProperty().isNotEmpty());
        details.managedProperty().bind(details.visibleProperty());
        table.getSelectionModel().selectedItemProperty().addListener((property, previous, selection) ->
                details.setText(selection == null ? "" : messages.observedDetails(selection.group())));
        VBox.setVgrow(table, Priority.ALWAYS);

        var pane = dialog.getDialogPane();
        pane.setId("observed-settings");
        pane.getStylesheets().add(SlimdeoView.class.getResource("/slimdeo.css").toExternalForm());
        pane.setMinWidth(670);
        pane.setPrefWidth(Math.clamp(owner.getWidth() - 70, 690, 950));
        pane.setContent(new VBox(12, targetRow, scope, table, details, feedback));
        pane.getButtonTypes().add(new ButtonType(messages.text("passage.close"), ButtonBar.ButtonData.CANCEL_CLOSE));

        var task = new Task<Snapshot>() {
            @Override
            protected Snapshot call() throws Exception {
                return readHistory.call();
            }
        };
        task.setOnSucceeded(event -> {
            progress.setVisible(false);
            var history = task.getValue();
            showReport(history.forTarget(selectedTarget), table, status);
            target.valueProperty().addListener((property, previous, selection) ->
                    showReport(history.forTarget(selection), table, status));
            target.setDisable(table.getItems().isEmpty());
            pane.getScene().getWindow().sizeToScene();
            if (!table.getItems().isEmpty()) {
                target.requestFocus();
            }
        });
        task.setOnFailed(event -> {
            progress.setVisible(false);
            status.setText(messages.observedHistoryError(task.getException()));
            pane.getScene().getWindow().sizeToScene();
        });
        dialog.setOnShown(event -> Thread.ofVirtual().name("slimdeo-observed-settings").start(task));
        dialog.setOnHidden(event -> task.cancel(true));
        dialog.show();
    }

    private TableView<Summary> observationsTable() {
        var table = new TableView<Summary>();
        table.setId("history-observations");
        table.setAccessibleText(messages.text("history.title"));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setMinHeight(190);
        table.setPrefHeight(245);
        table.setVisible(false);
        table.managedProperty().bind(table.visibleProperty());
        table.getColumns().setAll(List.of(
                column("history.source", 218, 132, summary -> source(summary.group())),
                column("history.setting", 167, 130, summary -> messages.observedSetting(summary.group())),
                column("history.proof", 125, 102, summary -> messages.observedProofPolicy(summary.group())),
                column("history.measured", 124, 92, summary -> count(summary.testedSources())),
                column("history.eligible", 106, 90, summary -> count(summary.eligibleSources())),
                column("history.gain", 123, 92,
                        summary -> summary.medianSizeGainPercent().map(messages::observedGain)
                                .orElseGet(() -> messages.text("history.gainUnavailable")))));
        return table;
    }

    private void showReport(Report report, TableView<Summary> table, Label status) {
        var selection = table.getSelectionModel().getSelectedItem();
        table.getItems().setAll(report.summaries());
        boolean hasResults = !report.summaries().isEmpty();
        table.setVisible(hasResults);
        if (hasResults) {
            var selected = selection == null ? null : report.summaries().stream()
                    .filter(summary -> summary.group().equals(selection.group())).findFirst().orElse(null);
            table.getSelectionModel().select(selected == null ? table.getItems().getFirst() : selected);
        }
        status.setText(messages.observedCoverage(report));
    }

    private TableColumn<Summary, String> column(String title, double preferredWidth, double minimumWidth,
                                                 Function<Summary, String> value) {
        var column = new TableColumn<Summary, String>(messages.text(title));
        column.setPrefWidth(preferredWidth);
        column.setMinWidth(minimumWidth);
        column.setSortable(false);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        return column;
    }

    private String source(RecipeGroup group) {
        var profile = group.source();
        return messages.format("history.sourceCell", profile.codec(), Integer.toString(profile.width()),
                Integer.toString(profile.height()), profile.pixelFormat());
    }

    private String count(int value) {
        return messages.format("history.count", value);
    }

    private static Label wrappedLabel(String text) {
        var label = new Label(text);
        label.setWrapText(true);
        label.setMinWidth(0);
        label.setMaxWidth(Double.MAX_VALUE);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }
}
