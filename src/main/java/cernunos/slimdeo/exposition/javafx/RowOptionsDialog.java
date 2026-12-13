// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.BatchRequest.RowOptions;
import cernunos.slimdeo.application.batch.RowOptionsEdit;
import cernunos.slimdeo.application.batch.RowOptionsEdit.FieldEdit;
import cernunos.slimdeo.application.conversion.SelectLut;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

final class RowOptionsDialog {
    private final Stage owner;
    private final Messages messages;
    private final BatchFiles files;

    RowOptionsDialog(Stage owner, Messages messages, BatchFiles files) {
        this.owner = owner;
        this.messages = messages;
        this.files = files;
    }

    Optional<RowOptionsEdit> show(List<RowOptions> selection, List<Integer> targets, BatchRecipe batchRecipe,
                                  Optional<Path> batchOutput, Optional<String> batchTemplate, String batchSuffix) {
        var dialog = new Dialog<RowOptionsEdit>();
        dialog.initOwner(owner);
        dialog.setTitle(messages.text("batch.selection.edit"));
        dialog.setHeaderText(messages.format("batch.selection.applyTo", selection.size()));
        var pane = dialog.getDialogPane();
        pane.setNodeOrientation(owner.getScene().getEffectiveNodeOrientation());

        var content = new GridPane();
        content.setHgap(16);
        content.setVgap(12);
        content.setPadding(new Insets(8));
        var headingColumn = new ColumnConstraints();
        headingColumn.setPercentWidth(42);
        var controlColumn = new ColumnConstraints();
        controlColumn.setPercentWidth(58);
        controlColumn.setHgrow(Priority.ALWAYS);
        content.getColumnConstraints().setAll(headingColumn, controlColumn);
        pane.setPrefWidth(670);
        pane.setContent(content);

        var target = choice("batch-selection-target", targets, Object::toString);
        addRow(content, 0, "conversion.target", currentRecipe(selection, RowOptions::targetVmaf,
                batchRecipe.targetVmaf(), Object::toString), target, target);

        var audio = choice("batch-selection-audio", List.of(AudioMode.values()), messages::audioMode);
        addRow(content, 1, "batch.audio", currentRecipe(selection, RowOptions::audioMode,
                batchRecipe.audioMode(), messages::audioMode), audio, audio);

        var rendering = renderingRow(dialog, content, selection, batchRecipe.videoTreatment());
        var folder = folderRow(dialog, content, selection, batchOutput);
        var naming = namingRow(content, selection, batchTemplate, batchSuffix);
        Runnable fitDialog = () -> Platform.runLater(() -> {
            if (dialog.isShowing()) {
                pane.getScene().getWindow().sizeToScene();
            }
        });
        naming.choice().valueProperty().addListener((property, previous, next) -> fitDialog.run());
        naming.invalid().addListener((property, previous, next) -> fitDialog.run());

        var apply = new ButtonType(messages.text("batch.selection.apply"), ButtonData.OK_DONE);
        var cancel = new ButtonType(messages.text("batch.selection.cancel"), ButtonData.CANCEL_CLOSE);
        pane.getButtonTypes().setAll(apply, cancel);
        var untouched = Bindings.createBooleanBinding(
                () -> List.of(target, audio, rendering.choice(), folder, naming.choice()).stream()
                        .allMatch(field -> field.getSelectionModel().getSelectedIndex() == 0),
                target.valueProperty(), audio.valueProperty(), rendering.choice().valueProperty(),
                folder.valueProperty(), naming.choice().valueProperty());
        pane.lookupButton(apply).disableProperty().bind(untouched.or(naming.invalid()).or(rendering.busy()));
        dialog.setOnShown(event -> target.requestFocus());
        dialog.setResultConverter(action -> action == apply ? new RowOptionsEdit(
                selectedEdit(target), selectedEdit(audio), selectedEdit(rendering.choice()), selectedEdit(folder),
                naming.suffixEdit(), naming.templateEdit()) : null);
        return dialog.showAndWait();
    }

    private RenderingControls renderingRow(Dialog<RowOptionsEdit> dialog, GridPane content,
                                            List<RowOptions> selection, VideoTreatment inherited) {
        var treatments = new ArrayList<>(selection.stream().flatMap(options -> options.videoTreatment().stream())
                .distinct().toList());
        if (!treatments.contains(VideoTreatment.PRESERVE)) {
            treatments.addFirst(VideoTreatment.PRESERVE);
        }
        if (!treatments.contains(inherited)) {
            treatments.add(inherited);
        }
        var lookLabels = lookLabels(treatments);
        var look = choice("batch-selection-rendering", treatments, lookLabels);
        String lookStatus = currentRecipe(selection, RowOptions::videoTreatment, inherited, lookLabels);
        var lutBusy = new SimpleBooleanProperty();
        var chooseLut = new Button(messages.text("batch.rendering.chooseLut"));
        chooseLut.setAccessibleHelp(messages.text("batch.rendering.help"));
        chooseLut.disableProperty().bind(lutBusy);
        var lutProblem = new Label();
        lutProblem.setWrapText(true);
        lutProblem.managedProperty().bind(lutProblem.textProperty().isNotEmpty());
        lutProblem.visibleProperty().bind(lutProblem.managedProperty());
        chooseLut.setOnAction(event -> chooseLut(dialog, look, treatments, lutProblem, lutBusy));
        addRow(content, 2, "batch.rendering", lookStatus, new VBox(4, look, chooseLut, lutProblem), look);
        return new RenderingControls(look, lutBusy);
    }

    private ChoiceBox<Choice<Path>> folderRow(Dialog<RowOptionsEdit> dialog, GridPane content,
                                              List<RowOptions> selection, Optional<Path> batchOutput) {
        var folder = this.<Path>choice("batch-selection-output-mode", List.of(), Path::toString);
        var chooseFolder = new Button(messages.text("batch.chooseOutput"));
        chooseFolder.setId("batch-selection-output");
        chooseFolder.setOnAction(event -> {
            var chooser = new DirectoryChooser();
            chooser.setTitle(messages.text("batch.chooseOutput"));
            var directory = chooser.showDialog(dialog.getDialogPane().getScene().getWindow());
            if (directory != null) {
                var path = directory.toPath().toAbsolutePath().normalize();
                var custom = setting(path, path.toString());
                folder.getItems().setAll(List.of(folder.getItems().get(0), folder.getItems().get(1), custom));
                folder.setValue(custom);
            }
        });
        String defaultFolder = batchOutput.map(Path::toString).orElseGet(() -> messages.text("batch.besideSource"));
        addRow(content, 3, "batch.outputFolder", current(selection, RowOptions::outputDirectory, defaultFolder,
                Path::toString), new VBox(4, folder, chooseFolder), folder);
        return folder;
    }

    private NamingControls namingRow(GridPane content, List<RowOptions> selection, Optional<String> batchTemplate,
                                     String batchSuffix) {
        var suffix = new TextField(commonValue(selection, RowOptions::suffix).orElse(batchSuffix));
        suffix.setId("batch-selection-suffix");
        suffix.setMinWidth(80);
        suffix.setPrefColumnCount(12);
        var template = new TextField(commonValue(selection, RowOptions::nameTemplate)
                .or(() -> batchTemplate).orElse(BatchSettings.DEFAULT_NAME_TEMPLATE));
        template.setId("batch-selection-name-template");
        template.setMinWidth(80);

        var mode = this.<String>choice("batch-selection-suffix-mode", List.of(), Function.identity());
        var customSuffix = new Choice<>(messages.text("batch.selection.customSuffix"),
                () -> FieldEdit.set(suffix.getText()));
        var customTemplate = new Choice<>(messages.text("batch.customName"),
                () -> FieldEdit.set(template.getText()));
        mode.getItems().addAll(List.of(customSuffix, customTemplate));
        var usingSuffix = mode.valueProperty().isEqualTo(customSuffix);
        var usingTemplate = mode.valueProperty().isEqualTo(customTemplate);
        var suffixInvalid = Bindings.createBooleanBinding(
                () -> usingSuffix.get() && !BatchRequest.validSuffix(suffix.getText()), usingSuffix, suffix.textProperty());
        var templateInvalid = Bindings.createBooleanBinding(
                () -> usingTemplate.get() && !BatchRequest.validNameTemplate(template.getText()),
                usingTemplate, template.textProperty());
        String suffixError = messages.text("batch.selection.invalidSuffix");
        String templateError = messages.text("batch.problem.INVALID_NAME_TEMPLATE");
        var invalid = suffixInvalid.or(templateInvalid);
        var error = new Label();
        error.setWrapText(true);
        error.textProperty().bind(Bindings.when(suffixInvalid).then(suffixError).otherwise(templateError));
        error.visibleProperty().bind(invalid);
        error.managedProperty().bind(invalid);
        suffix.accessibleHelpProperty().bind(Bindings.when(suffixInvalid).then(suffixError).otherwise(""));
        template.accessibleHelpProperty().bind(Bindings.when(templateInvalid).then(templateError).otherwise(""));
        suffix.setAccessibleText(messages.text("batch.suffix"));
        template.setAccessibleText(messages.text("batch.nameTemplate"));
        suffix.visibleProperty().bind(usingSuffix);
        suffix.managedProperty().bind(usingSuffix);
        var templateInput = BatchSettings.templateInput(messages, template);
        templateInput.visibleProperty().bind(usingTemplate);
        templateInput.managedProperty().bind(usingTemplate);

        String templateLabel = messages.text("batch.nameTemplate");
        Function<String, String> displayTemplate = value -> templateLabel + " · " + value;
        String defaultNaming = batchTemplate.map(displayTemplate).orElse(batchSuffix);
        String status = current(selection,
                options -> options.nameTemplate().map(displayTemplate).or(options::suffix), defaultNaming, Function.identity());
        addLabelledRow(content, 4, messages.text("batch.suffix") + " / " + templateLabel, status,
                new VBox(4, mode, suffix, templateInput, error), mode);
        return new NamingControls(mode, customSuffix, customTemplate, invalid);
    }

    private void chooseLut(Dialog<RowOptionsEdit> dialog, ChoiceBox<Choice<VideoTreatment>> look,
                           List<VideoTreatment> treatments, Label problem, SimpleBooleanProperty busy) {
        var dialogWindow = dialog.getDialogPane().getScene().getWindow();
        new BatchDialogs(dialogWindow, messages).chooseLut().ifPresent(path -> {
            var task = new Task<VideoTreatment>() {
                @Override
                protected VideoTreatment call() throws Exception {
                    return SelectLut.fromFile(path, files);
                }
            };
            problem.setText("");
            busy.set(true);
            task.setOnSucceeded(event -> {
                busy.set(false);
                var treatment = task.getValue();
                if (!treatments.contains(treatment)) {
                    treatments.add(treatment);
                }
                var labels = lookLabels(treatments);
                List<Choice<VideoTreatment>> choices = treatments.stream()
                        .map(value -> setting(value, labels.apply(value))).toList();
                var keep = look.getItems().get(0);
                var inherit = look.getItems().get(1);
                look.getItems().setAll(List.of(keep, inherit));
                look.getItems().addAll(choices);
                look.setValue(choices.get(treatments.indexOf(treatment)));
            });
            task.setOnFailed(event -> {
                busy.set(false);
                problem.setText(messages.lutError(task.getException()));
            });
            dialog.setOnHidden(event -> task.cancel(true));
            Thread.ofVirtual().name("slimdeo-selection-lut").start(task);
        });
    }

    private Function<VideoTreatment, String> lookLabels(List<VideoTreatment> treatments) {
        Map<Path, Long> counts = treatments.stream().flatMap(treatment -> treatment.lut().stream())
                .collect(Collectors.groupingBy(lut -> lut.path().getFileName(), Collectors.counting()));
        return treatment -> treatment.lut().map(lut -> {
            Path name = lut.path().getFileName();
            return messages.format("batch.rendering.savedLut",
                    counts.getOrDefault(name, 0L) > 1 ? lut.path() : name);
        }).orElseGet(() -> messages.text("batch.rendering.savedOriginal"));
    }

    private void addRow(GridPane content, int index, String key, String status, Node controls, Node focus) {
        addLabelledRow(content, index, messages.text(key), status, controls, focus);
    }

    private void addLabelledRow(GridPane content, int index, String caption, String status, Node controls, Node focus) {
        var label = new Label(caption);
        label.setLabelFor(focus);
        label.setWrapText(true);
        var current = new Label(status);
        current.setMinWidth(0);
        var hint = new Tooltip(status);
        hint.setWrapText(true);
        hint.setMaxWidth(520);
        current.setTooltip(hint);
        focus.setAccessibleHelp(status);
        content.addRow(index, new VBox(4, label, current), controls);
    }

    private <T> String current(List<RowOptions> selection, Function<RowOptions, Optional<T>> getter,
                               String inherited, Function<T, String> display) {
        var first = getter.apply(selection.getFirst());
        if (selection.stream().anyMatch(value -> !getter.apply(value).equals(first))) {
            return messages.text("batch.selection.mixed");
        }
        return first.map(value -> messages.format("batch.selection.current", display.apply(value)))
                .orElseGet(() -> inherited.isBlank() ? messages.text("batch.selection.useBatch")
                        : messages.format("batch.selection.currentInherited", inherited));
    }

    private <T> String currentRecipe(List<RowOptions> selection, Function<RowOptions, Optional<T>> getter,
                                     T inherited, Function<T, String> display) {
        var first = getter.apply(selection.getFirst());
        if (selection.stream().anyMatch(value -> !getter.apply(value).equals(first))
                && selection.stream().allMatch(value -> getter.apply(value).orElse(inherited).equals(inherited))) {
            return messages.format("batch.selection.mixedInheritance", display.apply(inherited));
        }
        return current(selection, getter, display.apply(inherited), display);
    }

    private static <T> Optional<T> commonValue(List<RowOptions> selection, Function<RowOptions, Optional<T>> getter) {
        var first = getter.apply(selection.getFirst());
        return selection.stream().allMatch(value -> getter.apply(value).equals(first)) ? first : Optional.empty();
    }

    private <T> ChoiceBox<Choice<T>> choice(String id, List<T> values, Function<T, String> display) {
        var box = new ChoiceBox<Choice<T>>();
        box.setId(id);
        box.getItems().add(new Choice<>(messages.text("batch.selection.keep"), FieldEdit::keep));
        box.getItems().add(new Choice<>(messages.text("batch.selection.useBatch"), FieldEdit::inherit));
        values.forEach(value -> box.getItems().add(setting(value, display.apply(value))));
        box.getSelectionModel().selectFirst();
        box.setMaxWidth(Double.MAX_VALUE);
        box.setMinWidth(0);
        return box;
    }

    private static <T> Choice<T> setting(T value, String label) {
        return new Choice<>(label, () -> FieldEdit.set(value));
    }

    private static <T> FieldEdit<T> selectedEdit(ChoiceBox<Choice<T>> box) {
        return box.getValue().edit().get();
    }

    private record RenderingControls(ChoiceBox<Choice<VideoTreatment>> choice, SimpleBooleanProperty busy) {
    }

    private record NamingControls(ChoiceBox<Choice<String>> choice, Choice<String> customSuffix,
                                  Choice<String> customTemplate, BooleanBinding invalid) {
        FieldEdit<String> suffixEdit() {
            return choice.getValue() == customTemplate ? FieldEdit.inherit() : selectedEdit(choice);
        }

        FieldEdit<String> templateEdit() {
            return choice.getValue() == customSuffix ? FieldEdit.inherit() : selectedEdit(choice);
        }
    }

    private record Choice<T>(String label, Supplier<FieldEdit<T>> edit) {
        @Override public String toString() {
            return label;
        }
    }
}
