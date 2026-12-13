// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

/** Commandes de destination et de qualité, lues ensemble au moment de préparer le plan. */
final class BatchSettings {
    static final String DEFAULT_NAME_TEMPLATE = "{nom}-{codec}-{cible}";

    private final Messages messages;
    private final ChoiceBox<Integer> target = new ChoiceBox<>();
    private final ChoiceBox<AudioMode> audio = new ChoiceBox<>();
    private final MenuButton rendering = new MenuButton();
    private final Label lutName = new Label();
    private final CheckBox preserveStructure = new CheckBox();
    private final Label outputPath = new Label();
    private final Button besideSource = new Button();
    private final TextField suffix = new TextField(BatchRequest.DEFAULT_SUFFIX);
    private final CheckBox customName = new CheckBox();
    private final TextField nameTemplate = new TextField(DEFAULT_NAME_TEMPLATE);
    private final VBox controls;
    private Optional<Path> outputDirectory = Optional.empty();
    private VideoTreatment videoTreatment = VideoTreatment.PRESERVE;

    BatchSettings(Messages messages, List<Integer> targets, Supplier<Optional<Path>> chooseOutput, Runnable chooseLut,
                  Runnable changed) {
        this.messages = messages;
        controls = new VBox(10, outputControls(chooseOutput, changed),
                recipeControls(targets, renderingControls(chooseLut, changed)), templateControls());
        updateOutputPath();
        preserveStructure.selectedProperty().addListener((property, previous, next) -> changed.run());
        suffix.textProperty().addListener((property, previous, next) -> changed.run());
        customName.selectedProperty().addListener((property, previous, next) -> changed.run());
        nameTemplate.textProperty().addListener((property, previous, next) -> changed.run());
        target.valueProperty().addListener((property, previous, next) -> changed.run());
        audio.valueProperty().addListener((property, previous, next) -> changed.run());
    }

    VBox control() {
        return controls;
    }

    Optional<Path> outputDirectory() {
        return outputDirectory;
    }

    boolean preserveStructure() {
        return outputDirectory.isPresent() && preserveStructure.isSelected();
    }

    String suffix() {
        return suffix.getText();
    }

    Optional<String> nameTemplate() {
        return customName.isSelected() ? Optional.of(nameTemplate.getText()) : Optional.empty();
    }

    int target() {
        return target.getValue();
    }

    AudioMode audioMode() {
        return audio.getValue();
    }

    VideoTreatment videoTreatment() {
        return videoTreatment;
    }

    void setVideoTreatment(VideoTreatment treatment) {
        videoTreatment = Objects.requireNonNull(treatment);
        var path = treatment.lut().map(VideoTreatment.Lut::path);
        rendering.setText(messages.text(path.isPresent() ? "batch.rendering.rec709" : "batch.rendering.original"));
        lutName.setText(path.map(Path::getFileName).map(Path::toString).orElse(""));
        lutName.setTooltip(path.map(Path::toString).map(Tooltip::new).orElse(null));
    }

    void setRetrySettings(int targetVmaf, AudioMode audioMode, VideoTreatment treatment) {
        outputDirectory = Optional.empty();
        preserveStructure.setSelected(false);
        updateOutputPath();
        suffix.setText(BatchRequest.DEFAULT_SUFFIX + "-2");
        customName.setSelected(false);
        nameTemplate.setText(DEFAULT_NAME_TEMPLATE);
        target.setValue(targetVmaf);
        audio.setValue(audioMode);
        setVideoTreatment(treatment);
    }

    private HBox outputControls(Supplier<Optional<Path>> chooseOutput, Runnable changed) {
        var label = new Label(messages.text("batch.outputFolder"));
        outputPath.setMinWidth(0);
        outputPath.setMaxWidth(Double.MAX_VALUE);
        outputPath.setTextOverrun(OverrunStyle.LEADING_ELLIPSIS);
        outputPath.getStyleClass().add("output-path");
        HBox.setHgrow(outputPath, Priority.ALWAYS);
        var tooltip = new Tooltip();
        tooltip.textProperty().bind(outputPath.textProperty());
        outputPath.setTooltip(tooltip);

        var choose = new Button(messages.text("batch.chooseOutput"));
        choose.setOnAction(event -> chooseOutput.get().ifPresent(path -> {
            outputDirectory = Optional.of(path);
            updateOutputPath();
            changed.run();
        }));
        besideSource.setText(messages.text("batch.useSourceFolders"));
        besideSource.setOnAction(event -> {
            outputDirectory = Optional.empty();
            updateOutputPath();
            changed.run();
        });
        var options = new HBox(8, label, outputPath, choose, besideSource);
        options.setAlignment(Pos.CENTER_LEFT);
        return options;
    }

    private FlowPane recipeControls(List<Integer> targets, HBox renderingControl) {
        target.getItems().setAll(targets);
        target.getSelectionModel().selectFirst();
        target.setId("batch-target");
        var targetLabel = new Label(messages.text("conversion.target"));
        targetLabel.setLabelFor(target);
        var targetHelp = messages.text("conversion.targetHelp");
        target.setAccessibleHelp(targetHelp);
        target.setTooltip(new Tooltip(targetHelp));
        var targetControl = new HBox(8, targetLabel, target);
        targetControl.setAlignment(Pos.CENTER_LEFT);

        suffix.setId("batch-suffix");
        suffix.setPrefColumnCount(9);
        suffix.disableProperty().bind(customName.selectedProperty());
        var suffixLabel = new Label(messages.text("batch.suffix"));
        suffixLabel.setLabelFor(suffix);
        var nameControl = new HBox(6, suffixLabel, suffix, new Label(".mkv"));
        nameControl.setAlignment(Pos.CENTER_LEFT);

        preserveStructure.setText(messages.text("batch.preserveStructure"));
        customName.setId("batch-name-template-toggle");
        customName.setText(messages.text("batch.customName"));
        var options = new FlowPane(18, 8, targetControl, audioControls(), renderingControl, nameControl,
                preserveStructure, customName);
        options.setAlignment(Pos.CENTER_LEFT);
        return options;
    }

    private HBox audioControls() {
        audio.setId("batch-audio");
        audio.getItems().setAll(AudioMode.values());
        audio.setConverter(new StringConverter<>() {
            @Override
            public String toString(AudioMode mode) {
                return mode == null ? "" : messages.audioMode(mode);
            }

            @Override
            public AudioMode fromString(String label) {
                return audio.getItems().stream().filter(mode -> messages.audioMode(mode).equals(label)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Unknown audio mode"));
            }
        });
        var tooltip = new Tooltip();
        tooltip.setMaxWidth(330);
        tooltip.setWrapText(true);
        audio.setTooltip(tooltip);
        audio.valueProperty().addListener((property, previous, mode) -> {
            if (mode != null) {
                var explanation = messages.text("batch.audio.help." + mode.name());
                tooltip.setText(explanation);
                audio.setAccessibleHelp(explanation);
            }
        });
        audio.getSelectionModel().select(AudioMode.AUTO);
        var label = new Label(messages.text("batch.audio"));
        label.setLabelFor(audio);
        var control = new HBox(8, label, audio);
        control.setAlignment(Pos.CENTER_LEFT);
        return control;
    }

    private HBox renderingControls(Runnable chooseLut, Runnable changed) {
        var original = new MenuItem(messages.text("batch.rendering.keep"));
        original.setId("batch-render-original");
        original.setOnAction(event -> {
            if (videoTreatment.lut().isPresent()) {
                setVideoTreatment(VideoTreatment.PRESERVE);
                changed.run();
            }
        });
        var apply = new MenuItem(messages.text("batch.rendering.chooseLut"));
        apply.setId("batch-render-select-lut");
        apply.setOnAction(event -> chooseLut.run());
        rendering.getItems().setAll(original, apply);
        rendering.setId("batch-rendering");
        var explanation = messages.text("batch.rendering.help");
        rendering.setAccessibleHelp(explanation);
        var tooltip = new Tooltip(explanation);
        tooltip.setMaxWidth(330);
        tooltip.setWrapText(true);
        rendering.setTooltip(tooltip);
        var label = new Label(messages.text("batch.rendering"));
        label.setLabelFor(rendering);
        lutName.setId("batch-rendering-lut");
        lutName.setMinWidth(0);
        lutName.setMaxWidth(240);
        lutName.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        lutName.visibleProperty().bind(lutName.textProperty().isNotEmpty());
        lutName.managedProperty().bind(lutName.visibleProperty());
        setVideoTreatment(VideoTreatment.PRESERVE);
        var control = new HBox(8, label, rendering, lutName);
        control.setAlignment(Pos.CENTER_LEFT);
        return control;
    }

    private HBox templateControls() {
        nameTemplate.setId("batch-name-template");
        var label = new Label(messages.text("batch.nameTemplate"));
        label.setLabelFor(nameTemplate);
        var input = templateInput(messages, nameTemplate);
        HBox.setHgrow(input, Priority.ALWAYS);
        var options = new HBox(8, label, input);
        options.setAlignment(Pos.CENTER_LEFT);
        options.visibleProperty().bind(customName.selectedProperty());
        options.managedProperty().bind(options.visibleProperty());
        return options;
    }

    static HBox templateInput(Messages messages, TextField input) {
        var tokens = new MenuButton(messages.text("batch.insertToken"));
        for (String token : BatchRequest.NAME_TOKENS) {
            var description = messages.text("batch.token." + token.substring(1, token.length() - 1));
            var item = new MenuItem(token + "  " + description);
            item.setOnAction(event -> {
                input.replaceSelection(token);
                input.requestFocus();
            });
            tokens.getItems().add(item);
        }
        HBox.setHgrow(input, Priority.ALWAYS);
        var options = new HBox(8, input, new Label(".mkv"), tokens);
        options.setAlignment(Pos.CENTER_LEFT);
        return options;
    }

    private void updateOutputPath() {
        outputPath.setText(outputDirectory.map(Path::toString).orElseGet(() -> messages.text("batch.besideSource")));
        preserveStructure.setDisable(outputDirectory.isEmpty());
        besideSource.setDisable(outputDirectory.isEmpty());
    }

}
