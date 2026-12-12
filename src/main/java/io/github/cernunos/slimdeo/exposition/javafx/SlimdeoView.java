// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.animation.PauseTransition;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Tooltip;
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
import io.github.cernunos.slimdeo.application.AnalyzeAv1Batch;
import io.github.cernunos.slimdeo.application.AnalyzeAv1Batch.Estimate;
import io.github.cernunos.slimdeo.application.BatchActionException;
import io.github.cernunos.slimdeo.application.BatchFiles;
import io.github.cernunos.slimdeo.application.BatchImportException;
import io.github.cernunos.slimdeo.application.BatchPlan;
import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.application.BatchRequest.InputOccurrence;
import io.github.cernunos.slimdeo.application.BatchStoreException;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.Update;
import io.github.cernunos.slimdeo.application.DurableAv1Batch;
import io.github.cernunos.slimdeo.application.DurableAv1Batch.RetryDraft;
import io.github.cernunos.slimdeo.application.DurableAv1Batch.Snapshot;
import io.github.cernunos.slimdeo.application.EncodingToolsProbe;
import io.github.cernunos.slimdeo.application.PassagePreview;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;
import io.github.cernunos.slimdeo.application.VideoInspector;
import io.github.cernunos.slimdeo.application.VideoTreatment;

public final class SlimdeoView {
    private final VideoInspector inspector;
    private final BatchFiles batchFiles;
    private final EncodingToolsProbe toolsProbe;
    private final PlanAv1Batch planner;
    private final DurableAv1Batch batch;
    private final AnalyzeAv1Batch analyzer;
    private final PassagePreview passagePreview;
    private final Messages messages;
    private final BatchTable rows;
    private final BatchResults batchResults;
    private final BatchResultControls resultControls;
    private final BatchSettings settings;
    private final List<Path> files = new ArrayList<>();
    private final LinkedHashSet<Path> folders = new LinkedHashSet<>();
    private final LinkedHashSet<Path> excludedSources = new LinkedHashSet<>();
    private final Set<InputOccurrence> excludedOccurrences = new LinkedHashSet<>();
    private final PauseTransition previewDelay = new PauseTransition(javafx.util.Duration.millis(250));
    private final CheckBox recursive = new CheckBox();
    private final Label feedback = new Label();
    private final ProgressBar phaseProgress = new ProgressBar();
    private final Label importProblem = new Label();
    private final Button addFiles = new Button();
    private final Button remove = new Button();
    private final Button clear = new Button();
    private final Button refresh = new Button();
    private final Button analyze = new Button();
    private final Button start = new Button();
    private final Button cancel = new Button();
    private final Button resume = new Button();
    private final Button newBatch = new Button();
    private final Button reload = new Button();
    private final Button originBatch = new Button();
    private final Button leaveRetry = new Button();
    private final Label savedSummary = new Label();
    private final VBox editor = new VBox(10);
    private final VBox draftControls = new VBox(10);
    private final HBox savedControls = new HBox(8);
    private FlowPane imports;
    private HBox retryControls;
    private Stage window;
    private BatchDialogs dialogs;
    private Task<BatchPlan> previewTask;
    private BatchPlan displayedPlan;
    private Snapshot savedBatch;
    private RetryDraft retryDraft;
    private Thread operation;
    private boolean runningBatch;
    private boolean runningAnalysis;
    private boolean queueAvailable;
    private boolean savedBehindDraft;

    public SlimdeoView(VideoInspector inspector, EncodingToolsProbe toolsProbe, PlanAv1Batch planner,
                       DurableAv1Batch batch, PassagePreview passagePreview, AnalyzeAv1Batch analyzer, Locale locale,
                       boolean bundledTools, BatchFiles batchFiles) {
        this.inspector = inspector;
        this.batchFiles = batchFiles;
        this.toolsProbe = toolsProbe;
        this.planner = planner;
        this.batch = batch;
        this.analyzer = analyzer;
        this.passagePreview = passagePreview;
        messages = new Messages(locale, bundledTools);
        rows = new BatchTable(messages);
        batchResults = new BatchResults(messages);
        resultControls = new BatchResultControls(messages, rows, id -> savedFileAction(id, batch::openSource),
                id -> savedFileAction(id, batch::openPublished), id -> savedFileAction(id, batch::showDestinationFolder),
                this::prepareRetry, this::showPassageComparison, this::clipboardStatus);
        settings = new BatchSettings(messages, batch.supportedTargets(),
                () -> chooseFolder("batch.chooseOutput"), this::chooseLut,
                () -> schedulePreview(true), this::recipeChanged);
    }

    public void show(Stage window) {
        this.window = window;
        dialogs = new BatchDialogs(window, messages);
        var help = new DesktopHelp(messages, dialogs);
        previewDelay.setOnFinished(event -> preview());
        rows.onSelectionChanged(this::refreshActions);
        installDropTarget();

        var title = new Label(messages.text("batch.title"));
        title.getStyleClass().add("batch-title");
        title.setMinWidth(Region.USE_PREF_SIZE);
        var inspect = new Button(messages.text("action.chooseVideo"));
        inspect.setOnAction(event -> inspectVideo());
        var history = new Button(messages.text("batch.history.button"));
        history.setId("batch-open-history");
        history.setAccessibleText(messages.text("batch.history.title"));
        history.setTooltip(new Tooltip(messages.text("batch.history.title")));
        history.setOnAction(event -> showHistory(Optional.empty()));
        var actions = new FlowPane(8, 8, inspect, history, journalMenu(), help.menu(this::showAbout, this::purgeAllData));
        actions.setAlignment(Pos.CENTER_RIGHT);
        HBox.setHgrow(actions, Priority.ALWAYS);
        var heading = new HBox(8, title, actions);
        heading.setAlignment(Pos.CENTER_LEFT);

        imports = importControls();
        retryControls = retryControls();
        draftControls.getChildren().setAll(imports, retryControls, settings.control(), tableControls());
        setUpSavedControls();
        editor.getChildren().setAll(heading, draftControls, savedControls);
        importProblem.setWrapText(true);
        importProblem.getStyleClass().add("import-problem");
        importProblem.visibleProperty().bind(importProblem.textProperty().isNotEmpty());
        importProblem.managedProperty().bind(importProblem.visibleProperty());

        VBox.setVgrow(rows.control(), Priority.ALWAYS);
        show(batchResults.control(), false);
        var content = new VBox(11, editor, importProblem, batchResults.control(), resultControls.control(),
                rows.control(), detailHeading(), rows.details(), runControls());
        content.getStyleClass().add("slimdeo");
        content.setPadding(new Insets(20));
        var scene = new Scene(content, 1000, 680);
        scene.getStylesheets().add(SlimdeoView.class.getResource("/slimdeo.css").toExternalForm());
        help.installShortcuts(scene, addFiles, this::canImport, analyze, start, resume, rows, resultControls.compareButton());
        window.setTitle(messages.text("app.title"));
        window.setMinWidth(760);
        window.setMinHeight(660);
        window.setScene(scene);
        recursive.selectedProperty().addListener((property, previous, next) -> schedulePreview(true));
        window.show();
        loadSavedBatch("");
    }

    private Label detailHeading() {
        var label = new Label(messages.text("batch.details"));
        label.setLabelFor(rows.details());
        label.getStyleClass().add("detail-title");
        return label;
    }

    private void showPassageComparison() {
        Snapshot snapshot = savedBatch;
        if (snapshot != null && snapshot.videoTreatment().lut().isEmpty()) {
            rows.selectedPassage().ifPresent(selected -> new PassageDialog(window, messages).show(selected.report(),
                    () -> batch.comparePublished(snapshot.id(), selected.rowId(), passagePreview,
                            PassagePreview.Position.MIDDLE)));
        }
    }

    private void showHistory(Optional<UUID> initialReport) {
        new BatchHistoryDialog(window, messages, batch, passagePreview, savedBatch == null || !savedBatch.resumable(),
                this::hasUnsavedDraft, this::showRetryDraft).show(initialReport);
    }

    private void savedFileAction(UUID rowId, SavedFileAction action) {
        var snapshot = savedBatch;
        if (snapshot != null) {
            feedback.setText(messages.text("batch.action.checking"));
            importProblem.setText("");
            startOperation(background(() -> {
                action.run(snapshot.id(), rowId);
                return null;
            }), ignored -> feedback.setText(""), failure -> {
                feedback.setText("");
                importProblem.setText(messages.batchActionError(failure));
            });
        }
    }

    @FunctionalInterface
    private interface SavedFileAction {
        void run(UUID batchId, UUID rowId) throws Exception;
    }

    private void clipboardStatus(boolean copied) {
        feedback.setText(messages.text(copied ? "batch.action.copied" : "batch.action.copyFailed"));
    }

    private MenuButton journalMenu() {
        var observed = new MenuItem(messages.text("history.open"));
        observed.setId("batch-observed-settings");
        observed.setOnAction(event -> showObservedSettings());
        var export = new MenuItem(messages.text("batch.journal.export"));
        export.setOnAction(event -> exportJournal());
        var purge = new MenuItem(messages.text("batch.journal.purge"));
        purge.setOnAction(event -> purgeJournal());
        var menu = new MenuButton(messages.text("batch.journal"), null, observed, export, purge);
        menu.setId("batch-journal");
        return menu;
    }

    private void showObservedSettings() {
        int target = savedBatch == null ? settings.target() : savedBatch.targetVmaf();
        new ObservedSettingsDialog(window, messages).show(batch.supportedTargets(), target, batch::observedSettings);
    }

    private void setUpSavedControls() {
        savedSummary.setId("batch-saved-summary");
        savedSummary.setWrapText(true);
        savedSummary.setMaxWidth(Double.MAX_VALUE);
        savedSummary.getStyleClass().add("saved-batch");
        HBox.setHgrow(savedSummary, Priority.ALWAYS);
        newBatch.setId("batch-new");
        newBatch.setText(messages.text("batch.new"));
        newBatch.setOnAction(event -> openNewBatch());
        originBatch.setId("batch-origin");
        originBatch.setText(messages.text("batch.history.origin"));
        originBatch.setOnAction(event -> showHistory(savedBatch.retryOf()));
        savedControls.setAlignment(Pos.CENTER_LEFT);
        savedControls.getChildren().setAll(savedSummary, originBatch, newBatch);
    }

    private HBox retryControls() {
        var hint = new Label(messages.text("batch.retry.draft"));
        hint.setWrapText(true);
        hint.setMinHeight(Region.USE_PREF_SIZE);
        hint.setMinWidth(0);
        hint.setMaxWidth(Double.MAX_VALUE);
        hint.getStyleClass().add("saved-batch");
        HBox.setHgrow(hint, Priority.ALWAYS);
        leaveRetry.setId("batch-retry-leave");
        leaveRetry.setMinWidth(Region.USE_PREF_SIZE);
        leaveRetry.setOnAction(event -> {
            if (savedBehindDraft) {
                loadSavedBatch("");
            } else {
                resetDraft();
            }
        });
        var controls = new HBox(8, hint, leaveRetry);
        controls.setAlignment(Pos.CENTER_LEFT);
        return controls;
    }

    private FlowPane importControls() {
        addFiles.setText(messages.text("batch.addFiles"));
        addFiles.setId("batch-add-files");
        addFiles.setOnAction(event -> chooseFiles());
        var addFolder = new Button(messages.text("batch.addFolder"));
        addFolder.setOnAction(event -> chooseFolder("batch.chooseFolder").ifPresent(folder -> {
            addFolder(folder);
            schedulePreview(true);
        }));
        recursive.setId("batch-recursive");
        recursive.setText(messages.text("batch.recursive"));
        return new FlowPane(8, 8, addFiles, addFolder, recursive);
    }

    private HBox tableControls() {
        remove.setText(messages.text("batch.remove"));
        remove.setOnAction(event -> removeSelectedImports());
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
            excludedOccurrences.clear();
            schedulePreview(true);
        });
        refresh.setText(messages.text("batch.refresh"));
        refresh.setOnAction(event -> schedulePreview(true));
        return new HBox(8, remove, clear, refresh);
    }

    private void removeSelectedImports() {
        BatchPlan plan = displayedPlan;
        if (plan == null) {
            return;
        }
        var selected = rows.selectedPlanPositions();
        var selectedCounts = new HashMap<Path, Integer>();
        var visibleCounts = new HashMap<Path, Integer>();
        for (int index = 0; index < plan.entries().size(); index++) {
            Path source = plan.entries().get(index).source();
            visibleCounts.merge(source, 1, Integer::sum);
            if (selected.contains(index)) {
                selectedCounts.merge(source, 1, Integer::sum);
            }
        }
        var removedSources = new LinkedHashSet<Path>();
        selectedCounts.forEach((source, count) -> {
            if (count.equals(visibleCounts.get(source))) {
                removedSources.add(source);
            }
        });
        Set<InputOccurrence> alreadyRemoved = Set.copyOf(excludedOccurrences);
        var ordinals = new HashMap<Path, Integer>();
        for (int index = 0; index < plan.entries().size(); index++) {
            Path source = plan.entries().get(index).source();
            int ordinal = ordinals.getOrDefault(source, 0) + 1;
            while (alreadyRemoved.contains(new InputOccurrence(source, ordinal))) {
                ordinal++;
            }
            ordinals.put(source, ordinal);
            if (selected.contains(index) && !removedSources.contains(source)) {
                excludedOccurrences.add(new InputOccurrence(source, ordinal));
            }
        }
        files.removeAll(removedSources);
        if (!folders.isEmpty()) {
            excludedSources.addAll(removedSources);
        }
        excludedOccurrences.removeIf(occurrence -> removedSources.contains(occurrence.source()));
        schedulePreview(true);
    }

    private VBox runControls() {
        feedback.setId("batch-feedback");
        feedback.setWrapText(true);
        feedback.setMinWidth(0);
        feedback.setMinHeight(Region.USE_PREF_SIZE);
        feedback.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(feedback, Priority.ALWAYS);
        start.setId("batch-start");
        start.setText(messages.text("batch.start"));
        start.getStyleClass().add("primary-action");
        start.setOnAction(event -> startBatch());
        analyze.setId("batch-analyze");
        analyze.setText(messages.text("analysis.run"));
        analyze.setOnAction(event -> analyzeBatch());
        cancel.setId("batch-cancel");
        cancel.setOnAction(event -> {
            cancel.setDisable(true);
            feedback.setText(messages.text(runningAnalysis ? "analysis.cancelling" : "batch.cancelling"));
            cancelOperation();
        });
        resume.setText(messages.text("batch.resume"));
        resume.setId("batch-resume");
        resume.getStyleClass().add("primary-action");
        resume.setOnAction(event -> resumeBatch());
        reload.setText(messages.text("batch.reload"));
        reload.setId("batch-reload");
        reload.setAccessibleHelp(messages.text("batch.refreshSavedHelp"));
        reload.setOnAction(event -> loadSavedBatch(""));
        List.of(cancel, reload, resume, analyze, start).forEach(button -> button.setMinWidth(Region.USE_PREF_SIZE));
        var controls = new HBox(10, feedback, cancel, reload, resume, analyze, start);
        controls.setAlignment(Pos.CENTER_LEFT);
        phaseProgress.setId("batch-phase-progress");
        phaseProgress.setMaxWidth(Double.MAX_VALUE);
        phaseProgress.setAccessibleText(messages.text("batch.progress.accessible"));
        return new VBox(6, phaseProgress, controls);
    }

    private void installDropTarget() {
        var table = rows.control();
        table.setOnDragOver(event -> {
            if (canImport() && event.getDragboard().hasFiles()) {
                event.acceptTransferModes(TransferMode.COPY);
            }
            event.consume();
        });
        table.setOnDragDropped(event -> {
            boolean accepted = canImport() && event.getDragboard().hasFiles();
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
            sources.folders().forEach(this::addFolder);
            addFiles(sources.files());
        }, failure -> importProblem.setText(messages.preparationError(failure)));
    }

    private record DroppedSources(List<Path> files, List<Path> folders) {}

    private void addFolder(Path folder) {
        folders.add(folder);
        excludedSources.removeIf(path -> path.startsWith(folder));
        excludedOccurrences.removeIf(occurrence -> occurrence.source().startsWith(folder));
    }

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
            excludedOccurrences.removeIf(occurrence -> occurrence.source().equals(path));
        }
        schedulePreview(true);
    }

    private Optional<Path> chooseFolder(String title) {
        var chooser = new DirectoryChooser();
        chooser.setTitle(messages.text(title));
        return Optional.ofNullable(chooser.showDialog(window)).map(file -> file.toPath().toAbsolutePath().normalize());
    }

    private void chooseLut() {
        dialogs.chooseLut().ifPresent(path -> {
            importProblem.setText("");
            startOperation(background(() -> VideoTreatment.applyLut(path, batchFiles)), treatment -> {
                if (!settings.videoTreatment().equals(treatment)) {
                    settings.setVideoTreatment(treatment);
                    clearAnalysis();
                }
            }, failure -> importProblem.setText(messages.lutError(failure)));
        });
    }

    private void recipeChanged() {
        importProblem.setText("");
        clearAnalysis();
    }

    private void schedulePreview(boolean clearProblem) {
        if (!canEditDraft()) {
            return;
        }
        clearAnalysis();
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
                settings.outputDirectory(), settings.preserveStructure(), settings.suffix(), excludedSources,
                settings.nameTemplate(), settings.target(), excludedOccurrences);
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
                if (retryDraft != null && !rows.hasSelection()) {
                    rows.focusResults();
                }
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
        int target = settings.target();
        var audioMode = settings.audioMode();
        var videoTreatment = settings.videoTreatment();
        var retry = retryDraft;
        displayedPlan = null;
        rows.showSaved(plan, List.of());
        runBatch(plan, List.of(), updates -> {
            if (retry == null) {
                batch.start(plan, target, audioMode, videoTreatment, updates);
            } else {
                batch.startRetry(retry, plan, target, audioMode, videoTreatment, updates);
            }
        });
    }

    private void analyzeBatch() {
        BatchPlan plan = displayedPlan;
        int target = settings.target();
        var audioMode = settings.audioMode();
        var videoTreatment = settings.videoTreatment();
        clearAnalysis();
        runningAnalysis = true;
        phaseProgress.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        cancel.setDisable(false);
        feedback.setText(messages.text("analysis.starting"));
        importProblem.setText("");

        var task = new Task<List<Estimate>>() {
            @Override
            protected List<Estimate> call() throws Exception {
                return analyzer.analyze(plan, target, audioMode, videoTreatment, index -> {
                    Path source = plan.entries().get(index).source();
                    updateMessage(messages.format("analysis.progress", source.getFileName().toString()));
                });
            }
        };
        task.messageProperty().addListener((property, previous, message) -> {
            if (runningAnalysis && !cancel.isDisabled() && !message.isBlank()) {
                feedback.setText(message);
            }
        });
        startOperation(task, estimates -> {
            rows.showEstimates(estimates, target);
            feedback.setText(messages.analysisSummary(estimates));
            rows.focusResults();
        }, failure -> {
            if (failure instanceof InterruptedException) {
                feedback.setText(messages.text("analysis.cancelled"));
                analyze.requestFocus();
            } else {
                feedback.setText(messages.batchPreview(plan));
                importProblem.setText(messages.analysisError(failure));
            }
        });
    }

    private void clearAnalysis() {
        if (rows.hasEstimates()) {
            rows.show(displayedPlan);
            feedback.setText(messages.batchPreview(displayedPlan));
        }
    }

    private void resumeBatch() {
        Snapshot snapshot = savedBatch;
        if (snapshot != null && snapshot.resumable()) {
            runBatch(snapshot.plan(), snapshot.updates(), updates -> batch.resume(snapshot.id(), updates));
        }
    }

    private void runBatch(BatchPlan plan, List<Update> previous, BatchRun.Work work) {
        runningBatch = true;
        resultControls.resetFilter();
        phaseProgress.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        cancel.setDisable(false);
        feedback.setText(messages.text("batch.starting"));
        importProblem.setText("");

        var run = new BatchRun(plan, previous, messages, rows::update, progress -> {
            if (!cancel.isDisabled()) {
                feedback.setText(progress.text());
                phaseProgress.setProgress(progress.fraction().orElse(ProgressBar.INDETERMINATE_PROGRESS));
            }
        });
        startOperation(run.start(work), done -> {
            run.finish();
            loadSavedBatch("");
        }, failure -> {
            run.finish();
            if (retryDraft != null && failure instanceof BatchActionException) {
                schedulePreview(false);
                importProblem.setText(messages.batchActionError(failure));
            } else {
                loadSavedBatch(messages.queueError(failure));
            }
        });
    }

    private void loadSavedBatch(String previousError) {
        if (!window.isShowing()) {
            return;
        }
        queueAvailable = false;
        feedback.setText(messages.text("batch.restoring"));
        startOperation(background(batch::restore), snapshot -> {
            boolean sameBatch = snapshot.filter(restored -> savedBatch != null && savedBatch.id().equals(restored.id()))
                    .isPresent();
            queueAvailable = true;
            importProblem.setText(previousError);
            retryDraft = null;
            savedBehindDraft = false;
            savedBatch = snapshot.orElse(null);
            if (savedBatch == null) {
                schedulePreview(false);
                addFiles.requestFocus();
            } else {
                if (!sameBatch) {
                    resultControls.resetFilter();
                }
                showSavedBatch(savedBatch);
                rows.control().requestFocus();
            }
            refreshActions();
        }, failure -> {
            feedback.setText("");
            importProblem.setText(messages.queueError(failure));
        });
    }

    private void showSavedBatch(Snapshot snapshot) {
        rows.showSaved(snapshot.plan(), snapshot.updates(), snapshot.rowIds());
        savedSummary.setText(messages.savedBatchSettings(snapshot));
        batchResults.show(BatchReport.from(snapshot));
        feedback.setText("");
    }

    private void openNewBatch() {
        Snapshot snapshot = savedBatch;
        if (snapshot == null || snapshot.resumable() && !dialogs.confirmArchive()) {
            return;
        }
        startOperation(background(() -> {
            batch.archive(snapshot.id());
            return null;
        }), ignored -> resetDraft(), failure -> loadSavedBatch(messages.queueError(failure)));
    }

    private void prepareRetry(List<UUID> selected) {
        var snapshot = savedBatch;
        if (snapshot == null || selected.isEmpty()) {
            return;
        }
        feedback.setText(messages.text("batch.retry.preparing"));
        importProblem.setText("");
        startOperation(background(() -> batch.prepareRetry(snapshot.id(), selected)), this::showRetryDraft, failure -> {
            feedback.setText("");
            importProblem.setText(messages.batchActionError(failure));
        });
    }

    private boolean hasUnsavedDraft() {
        return savedBatch == null && (!files.isEmpty() || !folders.isEmpty());
    }

    private void showRetryDraft(RetryDraft retry) {
        savedBehindDraft |= savedBatch != null;
        savedBatch = null;
        retryDraft = retry;
        queueAvailable = true;
        displayedPlan = null;
        rows.show(new BatchPlan(List.of()));
        files.clear();
        files.addAll(retry.sources());
        folders.clear();
        excludedSources.clear();
        excludedOccurrences.clear();
        settings.setRetrySettings(retry.targetVmaf(), retry.audioMode(), retry.videoTreatment());
        schedulePreview(true);
        rows.control().requestFocus();
    }

    private void resetDraft() {
        queueAvailable = true;
        savedBatch = null;
        retryDraft = null;
        savedBehindDraft = false;
        settings.setVideoTreatment(VideoTreatment.PRESERVE);
        files.clear();
        folders.clear();
        excludedSources.clear();
        excludedOccurrences.clear();
        schedulePreview(true);
        addFiles.requestFocus();
    }

    private void exportJournal() {
        dialogs.chooseJournalExport().ifPresent(path -> {
            importProblem.setText("");
            startOperation(background(() -> {
                batch.export(path);
                return path.getFileName();
            }), exported -> feedback.setText(messages.format("batch.journal.exported", exported)), failure -> {
                if (failure instanceof BatchStoreException journalFailure
                        && journalFailure.reason() == BatchStoreException.Reason.NO_ATTEMPTS) {
                    feedback.setText(messages.queueError(failure));
                } else {
                    importProblem.setText(messages.queueError(failure));
                }
            });
        });
    }

    private void purgeJournal() {
        if (!dialogs.confirmPurge()) {
            return;
        }
        startOperation(background(() -> {
            batch.purgeAttempts();
            return null;
        }), ignored -> {
            importProblem.setText("");
            feedback.setText(messages.text("batch.journal.purged"));
        }, failure -> importProblem.setText(messages.queueError(failure)));
    }

    private void purgeAllData() {
        if (!dialogs.confirmFullPurge()) {
            return;
        }
        startOperation(background(() -> {
            batch.purge();
            return null;
        }), ignored -> {
            resetDraft();
            importProblem.setText("");
            feedback.setText(messages.text("batch.data.purged"));
        }, failure -> importProblem.setText(messages.queueError(failure)));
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

    private void showAbout() {
        String details = messages.about(System.getProperty("slimdeo.version", messages.text("help.developmentVersion")),
                System.getProperty("java.runtime.version", ""), System.getProperty("os.name", ""),
                System.getProperty("os.arch", ""));
        runDiagnostic("help.about", messages.text("status.checkingTools"),
                () -> details + "\n\n" + messages.toolsStatus(toolsProbe.inspect()),
                error -> details + "\n\n" + messages.toolsError(error));
    }

    private void runDiagnostic(String title, String status, Callable<String> diagnostic,
                               Function<Throwable, String> describeError) {
        String previousStatus = feedback.getText();
        feedback.setText(status);
        startOperation(background(diagnostic), report -> completeDiagnostic(title, status, previousStatus, report),
                failure -> completeDiagnostic(title, status, previousStatus, describeError.apply(failure)));
    }

    private void completeDiagnostic(String title, String status, String previousStatus, String report) {
        if (status.equals(feedback.getText())) {
            feedback.setText(previousStatus);
        }
        dialogs.showReport(title, report);
    }

    private static <T> Task<T> background(Callable<T> work) {
        return new Task<>() {
            @Override
            protected T call() throws Exception {
                return work.call();
            }
        };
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
        runningAnalysis = false;
        refreshActions();
    }

    private void refreshActions() {
        boolean busy = operation != null;
        boolean hasInputs = !files.isEmpty() || !folders.isEmpty();
        boolean drafting = savedBatch == null && !runningBatch;
        boolean reviewing = queueAvailable && savedBatch != null && !runningBatch;
        editor.setDisable(busy);
        draftControls.setDisable(!queueAvailable);
        show(draftControls, drafting);
        show(imports, retryDraft == null);
        show(retryControls, retryDraft != null);
        leaveRetry.setText(messages.text(savedBehindDraft ? "batch.retry.back" : "batch.retry.cancel"));
        show(savedControls, savedBatch != null);
        show(originBatch, savedBatch != null && savedBatch.retryOf().isPresent());
        show(batchResults.control(), reviewing);
        show(resultControls.control(), reviewing);
        remove.setDisable(!canEditDraft() || displayedPlan == null || !rows.hasSelection());
        clear.setDisable(!hasInputs);
        refresh.setDisable(!hasInputs);
        start.setDisable(!canEditDraft() || displayedPlan == null
                || displayedPlan.entries().stream().noneMatch(BatchPlan.Entry::ready));
        show(start, drafting && queueAvailable);
        analyze.setDisable(!canEditDraft() || displayedPlan == null
                || displayedPlan.entries().stream().noneMatch(AnalyzeAv1Batch::canAnalyze));
        show(analyze, drafting && queueAvailable && !runningAnalysis);
        cancel.setText(messages.text(runningAnalysis ? "analysis.cancel" : "batch.cancel"));
        show(cancel, runningBatch || runningAnalysis);
        show(phaseProgress, runningBatch || runningAnalysis);
        show(resume, !runningBatch && savedBatch != null && savedBatch.resumable());
        resume.setDisable(busy || !queueAvailable);
        newBatch.setDisable(!queueAvailable);
        boolean treated = savedBatch != null && savedBatch.videoTreatment().lut().isPresent();
        resultControls.refresh(busy || !reviewing, reviewing && !savedBatch.resumable(), treated);
        reload.setText(messages.text(queueAvailable ? "batch.refreshSaved" : "batch.reload"));
        show(reload, !busy && !runningBatch && (!queueAvailable || savedBatch != null));
    }

    private boolean canEditDraft() {
        return operation == null && queueAvailable && savedBatch == null && !runningBatch;
    }

    private boolean canImport() {
        return canEditDraft() && retryDraft == null;
    }

    private static void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    public void cancelOperation() {
        stopPreview();
        if (operation != null) {
            // Let the worker clean up and deliver any publication already completed.
            operation.interrupt();
        }
    }

}
