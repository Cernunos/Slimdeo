// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.io.ByteArrayInputStream;
import java.util.concurrent.Callable;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Window;
import io.github.cernunos.slimdeo.application.PassagePreview.Comparison;
import io.github.cernunos.slimdeo.application.PassageReport;

final class PassageDialog {
    private final Window owner;
    private final Messages messages;

    PassageDialog(Window owner, Messages messages) {
        this.owner = owner;
        this.messages = messages;
    }

    void show(PassageReport report, Callable<Comparison> compare) {
        var dialog = new Dialog<Void>();
        dialog.initOwner(owner);
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.setTitle(messages.text("passage.title"));
        dialog.setHeaderText(messages.passageRange(report));
        dialog.setResizable(true);

        var original = new ImageView();
        original.setId("passage-original");
        var output = new ImageView();
        output.setId("passage-output");
        var images = new HBox(12, imageColumn("passage.original", original), imageColumn("passage.output", output));

        var progress = new ProgressIndicator();
        progress.setPrefSize(19, 19);
        progress.setMaxSize(19, 19);
        progress.managedProperty().bind(progress.visibleProperty());
        var status = new Label(messages.text("passage.loading"));
        status.setId("passage-status");
        status.setWrapText(true);
        var statusRow = new HBox(8, progress, status);
        statusRow.setAlignment(Pos.CENTER_LEFT);
        var guidance = new Label(messages.text("passage.guidance"));
        guidance.setWrapText(true);
        guidance.visibleProperty().bind(images.visibleProperty());
        guidance.managedProperty().bind(guidance.visibleProperty());
        var pane = dialog.getDialogPane();
        pane.setId("passage-comparison");
        pane.getStylesheets().add(SlimdeoView.class.getResource("/slimdeo.css").toExternalForm());
        pane.setPrefWidth(Math.clamp(owner.getWidth() - 60, 660, 880));
        pane.setContent(new VBox(12, images, statusRow, guidance));
        pane.getButtonTypes().add(new ButtonType(messages.text("passage.close"), ButtonBar.ButtonData.CANCEL_CLOSE));
        images.managedProperty().bind(images.visibleProperty());

        var task = new Task<Comparison>() {
            @Override
            protected Comparison call() throws Exception {
                return compare.call();
            }
        };
        task.setOnSucceeded(event -> {
            progress.setVisible(false);
            var comparison = task.getValue();
            var originalImage = new Image(new ByteArrayInputStream(comparison.sourcePng()));
            var outputImage = new Image(new ByteArrayInputStream(comparison.outputPng()));
            if (originalImage.isError() || outputImage.isError()) {
                status.setText(messages.text("passage.error.unavailable"));
                hideImages(images);
                return;
            }
            original.setImage(originalImage);
            output.setImage(outputImage);
            status.setText(messages.format("passage.offset", messages.formatDuration(comparison.offset())));
        });
        task.setOnFailed(event -> {
            progress.setVisible(false);
            status.setText(messages.passageError(task.getException()));
            hideImages(images);
        });
        dialog.setOnShown(event -> Thread.ofVirtual().name("slimdeo-passage-preview").start(task));
        dialog.setOnHidden(event -> task.cancel(true));
        dialog.show();
    }

    private static void hideImages(HBox images) {
        images.setVisible(false);
        var scene = images.getScene();
        if (scene != null && scene.getWindow() != null && scene.getWindow().isShowing()) {
            scene.getWindow().sizeToScene();
        }
    }

    private VBox imageColumn(String labelKey, ImageView image) {
        var label = new Label(messages.text(labelKey));
        label.getStyleClass().add("detail-title");
        image.setAccessibleText(label.getText());
        image.setPreserveRatio(true);
        var frame = new StackPane(image);
        frame.getStyleClass().add("passage-image");
        frame.setMinHeight(190);
        frame.setPrefHeight(300);
        image.fitWidthProperty().bind(frame.widthProperty().subtract(8));
        image.fitHeightProperty().bind(frame.heightProperty().subtract(8));
        var column = new VBox(6, label, frame);
        column.setMinWidth(0);
        column.setPrefWidth(370);
        HBox.setHgrow(column, Priority.ALWAYS);
        return column;
    }
}
