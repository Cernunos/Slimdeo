// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.ArrayList;
import java.util.stream.Collectors;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import cernunos.slimdeo.application.batch.BatchWorkspaceReport;
import cernunos.slimdeo.application.batch.BatchWorkspaceReport.VolumeEstimate;

final class BatchWorkspaceDialog {
    private BatchWorkspaceDialog() {
    }

    static void show(Window owner, Messages messages, BatchWorkspaceReport report) {
        var dialog = new Dialog<Void>();
        dialog.initOwner(owner);
        dialog.setTitle(messages.text("analysis.disk.title"));
        dialog.setResizable(true);
        var pane = dialog.getDialogPane();
        pane.setId("batch-disk-report");
        pane.getStyleClass().add("slimdeo");
        pane.getStylesheets().add(BatchWorkspaceDialog.class.getResource("/slimdeo.css").toExternalForm());
        pane.setPrefWidth(620);

        var content = new VBox(8, wrapped(messages.text("analysis.disk.scope")));
        if (report.unavailableDestinations() > 0) {
            content.getChildren().add(wrapped(messages.format("analysis.disk.unknown", report.unavailableDestinations())));
        }
        var close = new ButtonType(messages.text("passage.close"), ButtonBar.ButtonData.CANCEL_CLOSE);
        pane.getButtonTypes().add(close);
        var closeButton = pane.lookupButton(close);
        if (!report.volumes().isEmpty()) {
            var volumes = addVolumes(content, messages, report);
            dialog.setOnShown(event -> volumes.requestFocus());
        } else {
            if (report.unavailableDestinations() == 0) {
                content.getChildren().add(wrapped(messages.text("analysis.disk.empty")));
            }
            dialog.setOnShown(event -> closeButton.requestFocus());
        }
        pane.setContent(content);
        pane.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ESCAPE) {
                dialog.close();
                event.consume();
            }
        });
        dialog.showAndWait();
    }

    private static ListView<VolumeEstimate> addVolumes(VBox content, Messages messages, BatchWorkspaceReport report) {
        var volumes = new ListView<VolumeEstimate>();
        volumes.setId("batch-disk-volumes");
        volumes.setPrefHeight(145);
        volumes.getItems().setAll(report.volumes());
        var counts = report.volumes().stream().collect(Collectors.groupingBy(VolumeEstimate::name, Collectors.counting()));
        volumes.setCellFactory(ignored -> new ListCell<>() {
            @Override
            protected void updateItem(VolumeEstimate volume, boolean empty) {
                super.updateItem(volume, empty);
                if (empty || volume == null) {
                    setText(null);
                } else if (volume.name().isBlank()) {
                    setText(volume.directory().toString());
                } else {
                    setText(counts.get(volume.name()) == 1 ? volume.name()
                            : volume.name() + " · " + volume.directory());
                }
            }
        });
        var volumeLabel = new Label(messages.text("analysis.disk.volumeList"));
        volumeLabel.setLabelFor(volumes);
        volumes.setAccessibleText(volumeLabel.getText());

        var details = new TextArea();
        details.setId("batch-disk-details");
        details.setEditable(false);
        details.setWrapText(true);
        details.setPrefRowCount(7);
        var detailLabel = new Label(messages.text("analysis.disk.volumeDetails"));
        detailLabel.setLabelFor(details);
        volumes.getSelectionModel().selectedItemProperty().addListener((property, previous, selection) ->
                details.setText(selection == null ? "" : describe(messages, selection)));
        volumes.getSelectionModel().selectFirst();
        VBox.setVgrow(details, Priority.ALWAYS);
        content.getChildren().addAll(volumeLabel, volumes, detailLabel, details);
        return volumes;
    }

    static String describe(Messages messages, VolumeEstimate volume) {
        var lines = new ArrayList<String>();
        lines.add(messages.format("analysis.disk.volumePath", volume.directory()));
        lines.add(volume.peakBytes().isPresent()
                ? messages.format("analysis.disk.peak", messages.fileSize(volume.peakBytes().getAsLong()))
                : messages.text("analysis.disk.unavailable"));
        lines.add(volume.usableBytes().isPresent()
                ? messages.format("analysis.disk.free", messages.fileSize(volume.usableBytes().getAsLong()))
                : messages.text("analysis.disk.freeUnavailable"));
        lines.add(messages.format("analysis.disk.coverage", volume.coveredRows(), volume.totalRows()));
        if (volume.peakBytes().isPresent() && volume.coveredRows() < volume.totalRows()) {
            lines.add(messages.text("analysis.disk.partial"));
        }
        return String.join("\n", lines);
    }

    private static Label wrapped(String text) {
        var label = new Label(text);
        label.setWrapText(true);
        return label;
    }
}
