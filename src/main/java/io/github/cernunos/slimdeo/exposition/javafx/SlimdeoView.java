// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.animation.PauseTransition;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.input.KeyCode;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import io.github.cernunos.slimdeo.application.BatchFiles;
import io.github.cernunos.slimdeo.application.BatchImportException;
import io.github.cernunos.slimdeo.application.BatchPlan;
import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch;
import io.github.cernunos.slimdeo.application.EncodingToolsProbe;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;
import io.github.cernunos.slimdeo.application.VideoInspector;

public final class SlimdeoView {
    private final VideoInspector inspector;
    private final EncodingToolsProbe toolsProbe;
    private final PlanAv1Batch planner;
    private final ConvertAv1Batch converter;
    private final Messages messages;
    private final BatchTable rows;
    private final BatchSettings settings;
    private final List<Path> files = new ArrayList<>();
    private final LinkedHashSet<Path> folders = new LinkedHashSet<>();
    private final LinkedHashSet<Path> excludedSources = new LinkedHashSet<>();
    private final PauseTransition previewDelay = new PauseTransition(javafx.util.Duration.millis(250));
    private final CheckBox recursive = new CheckBox();
    private final Label feedback = new Label();
    private final Label importProblem = new Label();
    private final Button addFiles = new Button();
    private final Button remove = new Button();
    private final Button clear = new Button();
    private final Button refresh = new Button();
    private final Button start = new Button();
    private final Button cancel = new Button();
    private final VBox editor = new VBox(10);
    private Stage window;
    private Task<BatchPlan> previewTask;
    private BatchPlan displayedPlan;
    private Thread operation;
    private boolean runningBatch;

    public SlimdeoView(VideoInspector inspector, EncodingToolsProbe toolsProbe, PlanAv1Batch planner,
                       ConvertAv1Batch converter, Locale locale) {
        this.inspector = inspector;
        this.toolsProbe = toolsProbe;
        this.planner = planner;
        this.converter = converter;
        messages = new Messages(locale);
        rows = new BatchTable(messages);
        settings = new BatchSettings(messages, converter.supportedTargets(),
                () -> chooseFolder("batch.chooseOutput"), () -> schedulePreview(true));
    }

    public void show(Stage window) {
        this.window = window;
        previewDelay.setOnFinished(event -> preview());
        rows.control().getSelectionModel().selectedItemProperty().addListener((property, previous, selected) ->
                refreshActions());
        installDropTarget();

        var title = new Label(messages.text("batch.title"));
        title.getStyleClass().add("batch-title");
        var inspect = new Button(messages.text("action.chooseVideo"));
        inspect.setOnAction(event -> inspectVideo());
        var tools = new Button(messages.text("action.checkAv1Tools"));
        tools.setOnAction(event -> runDiagnostic("action.checkAv1Tools", messages.text("status.checkingTools"),
                () -> messages.toolsStatus(toolsProbe.inspect()), messages::toolsError));
        var heading = new HBox(8, title, spacer(), inspect, tools);
        heading.setAlignment(Pos.CENTER_LEFT);

        editor.getChildren().setAll(heading, importControls(), settings.control(), tableControls());
        var selection = new Label(messages.text("batch.details"));
        selection.setLabelFor(rows.details());
        selection.getStyleClass().add("detail-title");
        importProblem.setWrapText(true);
        importProblem.getStyleClass().add("import-problem");
        importProblem.visibleProperty().bind(importProblem.textProperty().isNotEmpty());
        importProblem.managedProperty().bind(importProblem.visibleProperty());

        VBox.setVgrow(rows.control(), Priority.ALWAYS);
        var content = new VBox(11, editor, importProblem, rows.control(), selection, rows.details(), runControls());
        content.getStyleClass().add("slimdeo");
        content.setPadding(new Insets(20));
        var scene = new Scene(content, 1000, 680);
        scene.getStylesheets().add(SlimdeoView.class.getResource("/slimdeo.css").toExternalForm());
        window.setTitle(messages.text("app.title"));
        window.setMinWidth(760);
        window.setMinHeight(620);
        window.setScene(scene);
        recursive.selectedProperty().addListener((property, previous, next) -> schedulePreview(true));
        refreshActions();
        window.show();
        addFiles.requestFocus();
    }

    private FlowPane importControls() {
        addFiles.setText(messages.text("batch.addFiles"));
        addFiles.setId("batch-add-files");
        addFiles.setOnAction(event -> chooseFiles());
        var addFolder = new Button(messages.text("batch.addFolder"));
        addFolder.setOnAction(event -> chooseFolder("batch.chooseFolder").ifPresent(folder -> {
            folders.add(folder);
            excludedSources.removeIf(path -> path.startsWith(folder));
            schedulePreview(true);
        }));
        recursive.setId("batch-recursive");
        recursive.setText(messages.text("batch.recursive"));
        return new FlowPane(8, 8, addFiles, addFolder, recursive);
    }

    private HBox tableControls() {
        remove.setText(messages.text("batch.remove"));
        remove.setOnAction(event -> {
            List<Path> selected = rows.selectedSources();
            files.removeAll(selected);
            if (!folders.isEmpty()) {
                excludedSources.addAll(selected);
            }
            schedulePreview(true);
        });
        rows.control().setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.DELETE && !remove.isDisabled()) {
                remove.fire();
                event.consume();
            }
        });
        clear.setText(messages.text("batch.clear"));
        clear.setOnAction(event -> {
            files.clear();
            folders.clear();
            excludedSources.clear();
            schedulePreview(true);
        });
        refresh.setText(messages.text("batch.refresh"));
        refresh.setOnAction(event -> schedulePreview(true));
        return new HBox(8, remove, clear, refresh);
    }

    private HBox runControls() {
        feedback.setId("batch-feedback");
        feedback.setWrapText(true);
        feedback.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(feedback, Priority.ALWAYS);
        start.setId("batch-start");
        start.setText(messages.text("batch.start"));
        start.getStyleClass().add("primary-action");
        start.setOnAction(event -> startBatch());
        cancel.setId("batch-cancel");
        cancel.setText(messages.text("batch.cancel"));
        cancel.managedProperty().bind(cancel.visibleProperty());
        cancel.setOnAction(event -> {
            cancel.setDisable(true);
            feedback.setText(messages.text("batch.cancelling"));
            cancelOperation();
        });
        var controls = new HBox(10, feedback, cancel, start);
        controls.setAlignment(Pos.CENTER_LEFT);
        return controls;
    }

    private void installDropTarget() {
        var table = rows.control();
        table.setOnDragOver(event -> {
            if (operation == null && event.getDragboard().hasFiles()) {
                event.acceptTransferModes(TransferMode.COPY);
            }
            event.consume();
        });
        table.setOnDragDropped(event -> {
            boolean accepted = operation == null && event.getDragboard().hasFiles();
            if (accepted) {
                addDroppedFiles(event.getDragboard().getFiles().stream().map(File::toPath).toList());
            }
            event.setDropCompleted(accepted);
            event.consume();
        });
    }

    private void addDroppedFiles(List<Path> inputs) {
        var task = new Task<DroppedSources>() {
            @Override
            protected DroppedSources call() throws Exception {
                var droppedFiles = new ArrayList<Path>();
                var droppedFolders = new ArrayList<Path>();
                for (Path input : inputs) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedException();
                    }
                    Path path = input.toAbsolutePath().normalize();
                    (planner.isImportDirectory(path) ? droppedFolders : droppedFiles).add(path);
                }
                return new DroppedSources(droppedFiles, droppedFolders);
            }
        };
        startOperation(task, sources -> {
            for (Path folder : sources.folders()) {
                folders.add(folder);
                excludedSources.removeIf(path -> path.startsWith(folder));
            }
            addFiles(sources.files());
        }, failure -> importProblem.setText(messages.preparationError(failure)));
    }

    private record DroppedSources(List<Path> files, List<Path> folders) {}

    private void chooseFiles() {
        var chooser = new FileChooser();
        chooser.setTitle(messages.text("batch.chooseFiles"));
        var patterns = BatchFiles.VIDEO_EXTENSIONS.stream().map(extension -> "*." + extension).toList();
        chooser.getExtensionFilters().setAll(
                new FileChooser.ExtensionFilter(messages.text("batch.videoFiles"), patterns),
                new FileChooser.ExtensionFilter(messages.text("batch.allFiles"), "*"));
        List<File> selection = chooser.showOpenMultipleDialog(window);
        if (selection != null) {
            addFiles(selection.stream().map(File::toPath).toList());
        }
    }

    private void addFiles(List<Path> additions) {
        for (Path input : additions) {
            Path path = input.toAbsolutePath().normalize();
            files.add(path);
            excludedSources.remove(path);
        }
        schedulePreview(true);
    }

    private Optional<Path> chooseFolder(String title) {
        var chooser = new DirectoryChooser();
        chooser.setTitle(messages.text(title));
        return Optional.ofNullable(chooser.showDialog(window)).map(file -> file.toPath().toAbsolutePath().normalize());
    }

    private void schedulePreview(boolean clearProblem) {
        displayedPlan = null;
        stopPreview();
        if (clearProblem) {
            importProblem.setText("");
        }
        if (files.isEmpty() && folders.isEmpty()) {
            rows.show(new BatchPlan(List.of()));
            feedback.setText("");
        } else {
            feedback.setText(messages.text("batch.planning"));
            previewDelay.playFromStart();
        }
        refreshActions();
    }

    private void preview() {
        var request = new BatchRequest(files, folders.stream()
                .map(directory -> new BatchRequest.Folder(directory, recursive.isSelected())).toList(),
                settings.outputDirectory(), settings.preserveStructure(), settings.suffix(), excludedSources);
        var task = new Task<BatchPlan>() {
            @Override
            protected BatchPlan call() throws Exception {
                return planner.plan(request);
            }
        };
        task.setOnSucceeded(event -> {
            if (previewTask == task) {
                previewTask = null;
                displayedPlan = task.getValue();
                rows.show(displayedPlan);
                feedback.setText(messages.batchPreview(displayedPlan));
                refreshActions();
            }
        });
        task.setOnFailed(event -> {
            if (previewTask == task) {
                previewTask = null;
                Throwable failure = task.getException();
                importProblem.setText(messages.preparationError(failure));
                if (failure instanceof BatchImportException failedImport && folders.remove(failedImport.directory())) {
                    // Preserve other inputs and rebuild their plan after removing the inaccessible folder.
                    schedulePreview(false);
                } else {
                    feedback.setText("");
                    refreshActions();
                }
            }
        });
        previewTask = task;
        Thread.ofPlatform().daemon().name("slimdeo-preview").start(task);
    }

    private void stopPreview() {
        previewDelay.stop();
        if (previewTask != null) {
            previewTask.cancel(true);
            previewTask = null;
        }
    }

    private void startBatch() {
        BatchPlan plan = displayedPlan;
        displayedPlan = null;
        runningBatch = true;
        cancel.setDisable(false);
        feedback.setText(messages.text("batch.starting"));

        var run = new BatchRun(plan, settings.target(), messages, rows::update, progress -> {
            if (!cancel.isDisabled()) {
                feedback.setText(progress);
            }
        });
        startOperation(run.start(converter), done -> {
            run.finish();
            feedback.setText(run.summary());
        }, failure -> {
            run.finish();
            feedback.setText(messages.conversionError(failure));
        });
    }

    private void inspectVideo() {
        var chooser = new FileChooser();
        chooser.setTitle(messages.text("dialog.chooseVideo"));
        File file = chooser.showOpenDialog(window);
        if (file != null) {
            runDiagnostic("dialog.chooseVideo", messages.format("status.inspecting", file.getName()),
                    () -> file.getName() + "\n\n" + messages.videoInformation(inspector.inspect(file.toPath())), messages::inspectionError);
        }
    }

    private void runDiagnostic(String title, String status, Callable<String> diagnostic,
                               Function<Throwable, String> describeError) {
        String previousStatus = feedback.getText();
        feedback.setText(status);
        var task = new Task<String>() {
            @Override
            protected String call() throws Exception {
                return diagnostic.call();
            }
        };
        startOperation(task, report -> showDiagnostic(title, status, previousStatus, report),
                failure -> showDiagnostic(title, status, previousStatus, describeError.apply(failure)));
    }

    private void showDiagnostic(String title, String status, String previousStatus, String report) {
        if (status.equals(feedback.getText())) {
            feedback.setText(previousStatus);
        }
        if (!window.isShowing()) {
            return;
        }
        var dialog = new Alert(Alert.AlertType.NONE, "", ButtonType.OK);
        dialog.initOwner(window);
        dialog.setTitle(messages.text("app.title"));
        dialog.setHeaderText(messages.text(title));
        var text = new TextArea(report);
        text.setEditable(false);
        text.setWrapText(true);
        text.setPrefColumnCount(54);
        text.setPrefRowCount(7);
        dialog.getDialogPane().setContent(text);
        dialog.show();
    }

    private <T> void startOperation(Task<T> task, Consumer<T> success, Consumer<Throwable> failure) {
        task.setOnSucceeded(event -> {
            finishOperation();
            success.accept(task.getValue());
        });
        task.setOnFailed(event -> {
            finishOperation();
            failure.accept(task.getException());
        });
        operation = Thread.ofPlatform().name("slimdeo-operation").unstarted(task);
        refreshActions();
        operation.start();
    }

    private void finishOperation() {
        operation = null;
        runningBatch = false;
        refreshActions();
    }

    private void refreshActions() {
        boolean busy = operation != null;
        boolean hasInputs = !files.isEmpty() || !folders.isEmpty();
        editor.setDisable(busy);
        remove.setDisable(!rows.hasSelection());
        clear.setDisable(!hasInputs);
        refresh.setDisable(!hasInputs);
        start.setDisable(busy || displayedPlan == null
                || displayedPlan.entries().stream().noneMatch(BatchPlan.Entry::ready));
        cancel.setVisible(runningBatch);
    }

    public void cancelOperation() {
        stopPreview();
        if (operation != null) {
            // Let the worker clean up and deliver any publication already completed.
            operation.interrupt();
        }
    }

    private static Region spacer() {
        var spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        return spacer;
    }
}
