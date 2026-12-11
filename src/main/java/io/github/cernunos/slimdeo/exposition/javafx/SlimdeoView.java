// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.io.File;
import java.nio.file.Path;
import java.text.DecimalFormatSymbols;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.function.Function;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.application.EncodingToolStatus;
import io.github.cernunos.slimdeo.application.EncodingToolsProbe;
import io.github.cernunos.slimdeo.application.VideoInfo;
import io.github.cernunos.slimdeo.application.VideoInspector;

public final class SlimdeoView {
    private final VideoInspector inspector;
    private final EncodingToolsProbe toolsProbe;
    private final ConvertAv1 converter;
    private final Locale locale;
    private final Messages messages;
    private final FlowPane actions = new FlowPane(12, 8);
    private final Label details = new Label();
    private final Button cancel = new Button();
    private Thread operation;

    public SlimdeoView(VideoInspector inspector, EncodingToolsProbe toolsProbe, ConvertAv1 converter, Locale locale) {
        this.inspector = inspector;
        this.toolsProbe = toolsProbe;
        this.converter = converter;
        this.locale = locale;
        messages = new Messages(locale);
    }

    public void show(Stage window) {
        var select = new Button(messages.text("action.chooseVideo"));
        var checkTools = new Button(messages.text("action.checkAv1Tools"));
        var convert = new Button(messages.text("action.convertAv1"));
        var target = new ChoiceBox<Integer>();
        target.getItems().setAll(converter.supportedTargets());
        target.getSelectionModel().selectFirst();
        var targetLabel = new Label(messages.text("conversion.target"));
        targetLabel.setLabelFor(target);
        var conversionControls = new HBox(8, targetLabel, target, convert);
        conversionControls.setAlignment(Pos.CENTER_LEFT);
        cancel.setText(messages.text("action.cancelConversion"));
        cancel.setVisible(false);
        cancel.managedProperty().bind(cancel.visibleProperty());
        details.setWrapText(true);
        select.setOnAction(event -> {
            File file = chooseInput(window, "dialog.chooseVideo");
            if (file != null) {
                runCheck(messages.format("status.inspecting", file.getName()),
                        () -> file.getName() + "\n\n" + describe(inspector.inspect(file.toPath())),
                        messages::inspectionError);
            }
        });
        checkTools.setOnAction(event -> runCheck(messages.text("status.checkingTools"),
                () -> describeTools(toolsProbe.inspect()), error -> messages.text("tools.error")));
        convert.setOnAction(event -> chooseConversionFiles(window, target.getValue()));
        cancel.setOnAction(event -> {
            cancel.setDisable(true);
            details.setText(messages.text("conversion.cancelling"));
            cancelOperation();
        });
        actions.getChildren().setAll(select, checkTools, conversionControls);

        var report = new ScrollPane(details);
        report.setFitToWidth(true);
        report.visibleProperty().bind(details.textProperty().isNotEmpty());
        report.managedProperty().bind(report.visibleProperty());
        VBox.setVgrow(report, Priority.ALWAYS);
        var content = new VBox(16, actions, cancel, report);
        content.setPadding(new Insets(24));
        window.setTitle(messages.text("app.title"));
        window.setMinWidth(360);
        window.setScene(new Scene(content, 560, 280));
        window.show();
    }

    private void chooseConversionFiles(Stage window, int targetVmaf) {
        File source = chooseInput(window, "dialog.chooseAv1Source");
        if (source == null) {
            return;
        }

        var outputChooser = new FileChooser();
        outputChooser.setTitle(messages.text("dialog.saveAv1"));
        outputChooser.setInitialDirectory(source.getParentFile());
        outputChooser.setInitialFileName(suggestedOutputName(source.getName()));
        outputChooser.getExtensionFilters().setAll(new FileChooser.ExtensionFilter("Matroska (*.mkv)", "*.mkv"));
        File destination = outputChooser.showSaveDialog(window);
        if (destination == null) {
            return;
        }
        if (!destination.getName().toLowerCase(Locale.ROOT).endsWith(".mkv")) {
            details.setText(messages.text("conversion.error.extension"));
            return;
        }
        runConversion(source.toPath(), destination.toPath(), targetVmaf);
    }

    private File chooseInput(Stage window, String title) {
        var chooser = new FileChooser();
        chooser.setTitle(messages.text(title));
        return chooser.showOpenDialog(window);
    }

    private static String suggestedOutputName(String sourceName) {
        int extension = sourceName.lastIndexOf('.');
        String baseName = extension > 0 ? sourceName.substring(0, extension) : sourceName;
        return baseName + "-av1.mkv";
    }

    private void runConversion(Path source, Path destination, int targetVmaf) {
        var task = new Task<String>() {
            @Override
            protected String call() throws Exception {
                try {
                    return messages.conversionResult(converter.convert(source, destination, targetVmaf,
                            step -> updateMessage(messages.text("conversion.progress." + step.name()))));
                } catch (InterruptedException stopped) {
                    return messages.text("conversion.cancelled");
                }
            }
        };
        runOperation(task, messages.text("conversion.progress.VALIDATING"), messages::conversionError, true);
    }

    private void runCheck(String status, Callable<String> action, Function<Throwable, String> describeError) {
        var task = new Task<String>() {
            @Override
            protected String call() throws Exception {
                return action.call();
            }
        };
        runOperation(task, status, describeError, false);
    }

    private void runOperation(Task<String> task, String status, Function<Throwable, String> describeError,
                              boolean cancellable) {
        actions.setDisable(true);
        cancel.setVisible(cancellable);
        cancel.setDisable(false);
        details.setText(status);
        Thread worker = Thread.ofPlatform().name("slimdeo-operation").unstarted(task);
        task.messageProperty().addListener((property, previous, message) -> {
            if (operation == worker && !cancel.isDisabled()) {
                details.setText(message);
            }
        });
        task.setOnSucceeded(event -> finishOperation(task.getValue()));
        task.setOnFailed(event -> finishOperation(describeError.apply(task.getException())));
        operation = worker;
        worker.start();
    }

    private void finishOperation(String text) {
        operation = null;
        actions.setDisable(false);
        cancel.setVisible(false);
        details.setText(text);
    }

    private String describeTools(EncodingToolStatus tools) {
        if (!tools.available()) {
            return messages.text("tools.unavailable");
        }
        return String.join("\n",
                messages.format("tools.svtAv1", availability(tools.svtAv1())),
                messages.format("tools.vmaf", availability(tools.vmaf())));
    }

    private String availability(boolean available) {
        return messages.text(available ? "tools.present" : "tools.missing");
    }

    private String describe(VideoInfo video) {
        String duration = video.duration().map(this::formatDuration)
                .orElseGet(() -> messages.text("report.unknownDuration"));
        String pixels = video.pixelFormat().isBlank() ? messages.text("report.unknownPixelFormat") : video.pixelFormat();
        return String.join("\n",
                messages.format("report.codec", video.codec()),
                messages.format("report.dimensions", Integer.toString(video.width()), Integer.toString(video.height())),
                messages.format("report.pixelFormat", pixels),
                messages.format("report.duration", duration),
                messages.format("report.fileSize", video.fileSizeBytes()));
    }

    private String formatDuration(Duration duration) {
        char decimalSeparator = DecimalFormatSymbols.getInstance(locale).getDecimalSeparator();
        return String.format(locale, "%d:%02d:%02d%c%03d", duration.toHours(), duration.toMinutesPart(),
                duration.toSecondsPart(), decimalSeparator, duration.toMillisPart());
    }

    public void cancelOperation() {
        if (operation != null) {
            // Let the worker clean up and report a completed publication if cancellation arrived too late.
            operation.interrupt();
        }
    }
}
