// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.io.File;
import java.text.DecimalFormatSymbols;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.function.Function;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import io.github.cernunos.slimdeo.application.EncodingToolStatus;
import io.github.cernunos.slimdeo.application.EncodingToolsProbe;
import io.github.cernunos.slimdeo.application.VideoInfo;
import io.github.cernunos.slimdeo.application.VideoInspector;

public final class SlimdeoView {
    private final VideoInspector inspector;
    private final EncodingToolsProbe toolsProbe;
    private final Locale locale;
    private final Messages messages;
    private final HBox actions = new HBox(12);
    private final Label details = new Label();
    private Task<String> operation;

    public SlimdeoView(VideoInspector inspector, EncodingToolsProbe toolsProbe, Locale locale) {
        this.inspector = inspector;
        this.toolsProbe = toolsProbe;
        this.locale = locale;
        messages = new Messages(locale);
    }

    public void show(Stage window) {
        var select = new Button(messages.text("action.chooseVideo"));
        var checkTools = new Button(messages.text("action.checkAv1Tools"));
        details.setWrapText(true);
        select.setOnAction(event -> {
            var chooser = new FileChooser();
            chooser.setTitle(messages.text("dialog.chooseVideo"));
            File file = chooser.showOpenDialog(window);
            if (file != null) {
                runCheck(messages.format("status.inspecting", file.getName()),
                        () -> file.getName() + "\n\n" + describe(inspector.inspect(file.toPath())),
                        messages::inspectionError);
            }
        });
        checkTools.setOnAction(event -> runCheck(messages.text("status.checkingTools"),
                () -> describeTools(toolsProbe.inspect()), error -> messages.text("tools.error")));
        actions.getChildren().setAll(select, checkTools);

        var content = new VBox(16, actions, details);
        content.setPadding(new Insets(24));
        window.setTitle(messages.text("app.title"));
        window.setMinWidth(360);
        window.setScene(new Scene(content, 560, 280));
        window.show();
    }

    private void runCheck(String status, Callable<String> action, Function<Throwable, String> describeError) {
        actions.setDisable(true);
        details.setText(status);
        var task = new Task<String>() {
            @Override
            protected String call() throws Exception {
                return action.call();
            }
        };
        task.setOnSucceeded(event -> {
            details.setText(task.getValue());
            actions.setDisable(false);
        });
        task.setOnFailed(event -> {
            details.setText(describeError.apply(task.getException()));
            actions.setDisable(false);
        });
        task.setOnCancelled(event -> actions.setDisable(false));
        operation = task;
        Thread.ofPlatform().name("slimdeo-check").start(task);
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
            operation.cancel();
        }
    }
}
