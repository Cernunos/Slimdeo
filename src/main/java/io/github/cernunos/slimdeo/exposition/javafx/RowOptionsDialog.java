// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import javafx.beans.binding.Bindings;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.BatchRecipe;
import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.application.BatchRequest.RowOptions;
import io.github.cernunos.slimdeo.application.VideoTreatment;

final class RowOptionsDialog {
    record Edit(Optional<RowOptions> options) {
    }

    private final Stage owner;
    private final Messages messages;

    RowOptionsDialog(Stage owner, Messages messages) {
        this.owner = owner;
        this.messages = messages;
    }

    Optional<Edit> show(int count, List<Integer> targets, RowOptions initial, VideoTreatment batchTreatment,
                        String batchSuffix, boolean hasOverrides) {
        var dialog = new Dialog<Edit>();
        dialog.initOwner(owner);
        dialog.setTitle(messages.text("batch.selection.edit"));
        dialog.setHeaderText(messages.format("batch.selection.applyTo", count));
        dialog.getDialogPane().setNodeOrientation(owner.getScene().getEffectiveNodeOrientation());
        var content = new GridPane();
        content.setHgap(12);
        content.setVgap(10);
        content.setPadding(new Insets(8));

        var target = choice(targets, initial.recipe().targetVmaf(), Object::toString);
        target.setId("batch-selection-target");
        addRow(content, 0, "conversion.target", target);
        var audio = choice(List.of(AudioMode.values()), initial.recipe().audioMode(), messages::audioMode);
        audio.setId("batch-selection-audio");
        addRow(content, 1, "batch.audio", audio);

        var looks = new ArrayList<>(List.of(VideoTreatment.PRESERVE));
        for (var treatment : List.of(batchTreatment, initial.recipe().videoTreatment())) {
            if (!looks.contains(treatment)) {
                looks.add(treatment);
            }
        }
        var look = choice(looks, initial.recipe().videoTreatment(), this::lookLabel);
        addRow(content, 2, "batch.rendering", look);

        var folder = new SimpleObjectProperty<>(initial.outputDirectory());
        var folderLabel = new Label();
        folderLabel.setMaxWidth(325);
        folderLabel.textProperty().bind(Bindings.createStringBinding(() -> folder.get().map(Path::toString)
                .orElseGet(() -> messages.text("batch.selection.inheritFolder")), folder));
        var path = new Tooltip();
        path.textProperty().bind(folderLabel.textProperty());
        folderLabel.setTooltip(path);
        var choose = new Button(messages.text("batch.chooseOutput"));
        choose.setId("batch-selection-output");
        choose.accessibleHelpProperty().bind(folderLabel.textProperty());
        choose.setOnAction(event -> {
            var chooser = new DirectoryChooser();
            chooser.setTitle(messages.text("batch.chooseOutput"));
            var directory = chooser.showDialog(dialog.getDialogPane().getScene().getWindow());
            if (directory != null) {
                folder.set(Optional.of(directory.toPath()));
            }
        });
        var inheritFolder = new Button(messages.text("batch.selection.inheritFolder"));
        inheritFolder.setOnAction(event -> folder.set(Optional.empty()));
        var folderControls = new VBox(4, folderLabel, new HBox(6, choose, inheritFolder));
        addRow(content, 3, "batch.outputFolder", folderControls).setLabelFor(choose);

        var customSuffix = new CheckBox(messages.text("batch.selection.customSuffix"));
        customSuffix.setSelected(initial.suffix().isPresent());
        var suffix = new TextField(initial.suffix().orElse(batchSuffix));
        suffix.setId("batch-selection-suffix");
        suffix.disableProperty().bind(customSuffix.selectedProperty().not());
        addRow(content, 4, "batch.suffix", new HBox(6, customSuffix, suffix)).setLabelFor(suffix);
        var invalidSuffix = new Label(messages.text("batch.selection.invalidSuffix"));
        var suffixInvalid = Bindings.createBooleanBinding(
                () -> customSuffix.isSelected() && !BatchRequest.validSuffix(suffix.getText()),
                customSuffix.selectedProperty(), suffix.textProperty());
        invalidSuffix.visibleProperty().bind(suffixInvalid);
        invalidSuffix.managedProperty().bind(invalidSuffix.visibleProperty());
        suffix.accessibleHelpProperty().bind(Bindings.when(suffixInvalid).then(invalidSuffix.getText()).otherwise(""));
        content.add(invalidSuffix, 1, 5);
        dialog.getDialogPane().setContent(content);

        var apply = new ButtonType(messages.text("batch.selection.apply"), ButtonData.OK_DONE);
        var clear = new ButtonType(messages.text("batch.selection.inherit"), ButtonData.OTHER);
        dialog.getDialogPane().getButtonTypes().add(apply);
        if (hasOverrides) {
            dialog.getDialogPane().getButtonTypes().add(clear);
        }
        var cancel = new ButtonType(messages.text("batch.selection.cancel"), ButtonData.CANCEL_CLOSE);
        dialog.getDialogPane().getButtonTypes().add(cancel);
        dialog.getDialogPane().lookupButton(apply).disableProperty().bind(suffixInvalid);
        dialog.setResultConverter(action -> {
            if (action == clear) {
                return new Edit(Optional.empty());
            }
            if (action != apply) {
                return null;
            }
            var recipe = new BatchRecipe(target.getValue(), audio.getValue(), look.getValue());
            return new Edit(Optional.of(new RowOptions(recipe, folder.get(),
                    customSuffix.isSelected() ? Optional.of(suffix.getText()) : Optional.empty())));
        });
        return dialog.showAndWait();
    }

    private String lookLabel(VideoTreatment treatment) {
        return treatment.lut().map(lut -> messages.format("batch.rendering.savedLut", lut.path().getFileName()))
                .orElseGet(() -> messages.text("batch.rendering.savedOriginal"));
    }

    private Label addRow(GridPane content, int index, String key, Node field) {
        var label = new Label(messages.text(key));
        label.setLabelFor(field);
        content.addRow(index, label, field);
        return label;
    }

    private static <T> ChoiceBox<T> choice(List<T> values, T selected, Function<T, String> display) {
        var box = new ChoiceBox<T>();
        box.getItems().setAll(values);
        box.setConverter(new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? "" : display.apply(value);
            }

            @Override
            public T fromString(String value) {
                throw new UnsupportedOperationException("This choice is selected from a list");
            }
        });
        box.setValue(selected);
        box.setMaxWidth(Double.MAX_VALUE);
        return box;
    }
}
