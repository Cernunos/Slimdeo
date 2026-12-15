// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.SplitPane;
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
import javafx.stage.WindowEvent;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.OriginalFileActions;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch.Report;
import cernunos.slimdeo.application.batch.BatchActionException;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.BatchRequest.InputOccurrence;
import cernunos.slimdeo.application.batch.BatchStoreException;
import cernunos.slimdeo.application.batch.BatchWorkspaceReport;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.DurableAv1Batch;
import cernunos.slimdeo.application.batch.DurableAv1Batch.RetryDraft;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.batch.PlanAv1Batch.ImportResult;
import cernunos.slimdeo.application.collections.FolderCollection;
import cernunos.slimdeo.application.collections.FolderCollections;
import cernunos.slimdeo.application.conversion.EncodingToolsProbe;
import cernunos.slimdeo.application.conversion.PassagePreview;
import cernunos.slimdeo.application.conversion.SelectLut;
import cernunos.slimdeo.application.desktop.LanguagePreferences;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.inspection.VideoInspector;
import cernunos.slimdeo.application.power.KeepAwake;
import cernunos.slimdeo.application.power.SleepPreference;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchQueue.Move;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.exposition.javafx.DraftPreviewState.Analysis;
import cernunos.slimdeo.exposition.javafx.DraftPreviewState.AnalysisOutcome;

public final class SlimdeoView {
    private final VideoInspector inspector;
    private final BatchFiles batchFiles;
    private final EncodingToolsProbe toolsProbe;
    private final PlanAv1Batch planner;
    private final DurableAv1Batch batch;
    private final AnalyzeAv1Batch analyzer;
    private final PassagePreview passagePreview;
    private final Messages messages;
    private final LanguagePreferences languagePreferences;
    private final KeepAwake keepAwake;
    private final SleepPreference sleepPreference;
    private final FolderCollections folderCollections;
    private final KeepAwakeControls awakeControls;
    private final BatchTable rows;
    private final BatchResults batchResults;
    private final BatchResultControls resultControls;
    private final BatchSettings settings;
    private final DraftPreview draftPreview;
    private final List<Path> files = new ArrayList<>();
    private final LinkedHashSet<Path> folders = new LinkedHashSet<>();
    private final LinkedHashSet<Path> excludedSources = new LinkedHashSet<>();
    private final Set<InputOccurrence> excludedOccurrences = new LinkedHashSet<>();
    private final Set<Path> excludedVerifiedOutputs = new LinkedHashSet<>();
    private final Map<Path, BatchRequest.RowOptions> rowOptions = new HashMap<>();
    private final CheckBox recursive = new CheckBox();
    private final CheckBox searchByContent = new CheckBox();
    private final BatchFeedback feedback = new BatchFeedback();
    private final ProgressBar phaseProgress = new ProgressBar();
    private final Label importProblem = new Label();
    private final Label importSummary = new Label();
    private final HBox importNotice = new HBox(8);
    private final Button importDetails = new Button();
    private final Button cancelImport = new Button();
    private final Button addFiles = new Button();
    private final Button openCollections = new Button();
    private final Button remove = new Button();
    private final Button clear = new Button();
    private final Button refresh = new Button();
    private final Button editRows = new Button();
    private final MenuButton verifiedActions = new MenuButton();
    private final MenuItem excludeVerified = new MenuItem();
    private final MenuItem includeVerified = new MenuItem();
    private final Button analyze = new Button();
    private final Button start = new Button();
    private final Button cancel = new Button();
    private final Button finishCurrent = new Button();
    private final Button moveEarlier = new Button();
    private final Button moveLater = new Button();
    private final Label queueLabel = new Label();
    private final FlowPane queueControls = new FlowPane(8, 6);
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
    private Optional<Locale> configuredLanguage;
    private Snapshot savedBatch;
    private RetryDraft retryDraft;
    private Thread operation;
    private BatchRun activeRun;
    private boolean runningBatch;
    private boolean runningAnalysis;
    private boolean openingCollection;
    private boolean queueAvailable;
    private boolean savedBehindDraft;
    private boolean finishRequested;
    private boolean closeAfterRun;

    public SlimdeoView(VideoInspector inspector, EncodingToolsProbe toolsProbe, PlanAv1Batch planner,
                       DurableAv1Batch batch, PassagePreview passagePreview, AnalyzeAv1Batch analyzer, Locale locale,
                       boolean bundledTools, BatchFiles batchFiles, LanguagePreferences languagePreferences,
                       Optional<Locale> configuredLanguage, KeepAwake keepAwake, SleepPreference sleepPreference,
                       boolean keepAwakeEnabled, boolean awakeMayDeferLock, FolderCollections folderCollections,
                       OriginalFileActions originals) {
        this.inspector = inspector;
        this.batchFiles = batchFiles;
        this.toolsProbe = toolsProbe;
        this.planner = planner;
        this.batch = batch;
        this.analyzer = analyzer;
        this.passagePreview = passagePreview;
        this.languagePreferences = languagePreferences;
        this.configuredLanguage = configuredLanguage;
        this.keepAwake = keepAwake;
        this.sleepPreference = sleepPreference;
        this.folderCollections = folderCollections;
        messages = new Messages(locale, bundledTools);
        awakeControls = new KeepAwakeControls(messages, keepAwakeEnabled, awakeMayDeferLock);
        draftPreview = new DraftPreview(planner, messages, this::previewStarted, feedback::setText,
                this::showPreview, this::previewFailed);
        rows = new BatchTable(messages);
        batchResults = new BatchResults(messages);
        resultControls = new BatchResultControls(messages, rows, new OriginalsDialog(messages, originals),
                id -> savedFileAction(id, batch::openSource), id -> savedFileAction(id, batch::openPublished),
                id -> savedFileAction(id, batch::showDestinationFolder), this::prepareRetry, this::showPassageComparison,
                this::clipboardStatus, id -> exportFile(dialogs.chooseBatchReportExport(path -> batch.exportDiagnosticReport(id, path))));
        settings = new BatchSettings(messages, batch.supportedTargets(),
                () -> chooseFolder("batch.chooseOutput"), this::chooseLut,
                () -> schedulePreview(true));
    }

    public void show(Stage window) {
        this.window = window;
        dialogs = new BatchDialogs(window, messages);
        var help = new DesktopHelp(messages, dialogs);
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
        var actions = new FlowPane(8, 8, inspect, history, journalMenu(),
                help.menu(this::showAbout, this::chooseLanguage, this::purgeAllData, batch.executionCheckpointPath()));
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
        setUpImportNotice();
        setUpQueueControls();

        show(batchResults.control(), false);
        var workspace = batchWorkspace();
        VBox.setVgrow(workspace, Priority.ALWAYS);
        var content = new VBox(8, editor, importProblem, importNotice, batchResults.control(), resultControls.control(),
                queueControls,
                workspace, runControls());
        content.getStyleClass().add("slimdeo");
        content.setPadding(new Insets(20));
        var scene = new Scene(content, 1000, 680);
        scene.getStylesheets().add(SlimdeoView.class.getResource("/slimdeo.css").toExternalForm());
        help.installShortcuts(scene, addFiles, this::canImport, analyze, start, resume, rows, resultControls.compareButton());
        window.setTitle(messages.text("app.title"));
        window.setMinWidth(760);
        window.setMinHeight(660);
        window.setScene(scene);
        window.setOnCloseRequest(this::requestClose);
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

    private SplitPane batchWorkspace() {
        var detailArea = new VBox(5, detailHeading(), rows.details());
        VBox.setVgrow(rows.details(), Priority.ALWAYS);
        var workspace = new SplitPane(rows.control(), detailArea);
        workspace.setId("batch-workspace");
        workspace.getStyleClass().add("batch-workspace");
        workspace.setMinHeight(0);
        workspace.setOrientation(Orientation.VERTICAL);
        workspace.setDividerPositions(0.60);
        return workspace;
    }

    private void setUpImportNotice() {
        importSummary.setWrapText(true);
        importSummary.setMinWidth(0);
        importSummary.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(importSummary, Priority.ALWAYS);
        importDetails.setText(messages.text("batch.import.details"));
        importDetails.setId("batch-import-issues");
        importDetails.setMinWidth(Region.USE_PREF_SIZE);
        importDetails.setOnAction(event ->
                draftPreview.current().ifPresent(result -> dialogs.showImportIssues(result.issues())));
        importNotice.setId("batch-import-notice");
        importNotice.getStyleClass().add("import-notice");
        importNotice.setAlignment(Pos.CENTER_LEFT);
        importNotice.getChildren().setAll(importSummary, importDetails);
        show(importNotice, false);
    }

    private void setUpQueueControls() {
        queueLabel.setText(messages.text("batch.queue.label"));
        moveEarlier.setId("batch-queue-earlier");
        moveEarlier.setText(messages.text("batch.queue.earlier"));
        moveEarlier.setOnAction(event -> moveWaitingRow(Move.EARLIER));
        moveLater.setId("batch-queue-later");
        moveLater.setText(messages.text("batch.queue.later"));
        moveLater.setOnAction(event -> moveWaitingRow(Move.LATER));
        for (var button : List.of(moveEarlier, moveLater)) {
            button.setMinWidth(Region.USE_PREF_SIZE);
            button.setAccessibleHelp(messages.text("batch.queue.moveHelp"));
            button.setTooltip(new Tooltip(messages.text("batch.queue.moveHelp")));
        }
        queueLabel.setTooltip(new Tooltip(messages.text("batch.queue.orderHelp")));
        queueLabel.setAccessibleHelp(messages.text("batch.queue.orderHelp"));
        queueControls.setId("batch-queue-controls");
        queueControls.setAlignment(Pos.CENTER_LEFT);
        queueControls.getChildren().setAll(queueLabel, moveEarlier, moveLater);
        show(queueControls, false);
    }

    private void showPassageComparison() {
        Snapshot snapshot = savedBatch;
        if (snapshot != null) {
            rows.selectedPassage().ifPresent(selected -> new PassageDialog(window, messages).show(selected.report(),
                    () -> batch.comparePublished(snapshot.id(), selected.rowId(), passagePreview,
                            PassagePreview.Position.MIDDLE)));
        }
    }

    private void showHistory(Optional<UUID> initialReport) {
        new BatchHistoryDialog(window, messages, batch, passagePreview, savedBatch == null || !savedBatch.resumable(),
                this::hasUnsavedDraft, this::showRetryDraft, resultControls.originals()).show(initialReport);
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
        export.setOnAction(event -> exportFile(dialogs.chooseJournalExport(batch::export)));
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
        searchByContent.setId("batch-search-by-content");
        searchByContent.setText(messages.text("batch.import.byContent"));
        String contentHelp = messages.text("batch.import.byContentHelp");
        searchByContent.setAccessibleHelp(contentHelp);
        searchByContent.setTooltip(new Tooltip(contentHelp));
        searchByContent.selectedProperty().addListener((property, previous, next) -> schedulePreview(true));
        openCollections.setId("batch-collections");
        openCollections.setText(messages.text("batch.collections.button"));
        openCollections.setOnAction(event -> showCollections());
        return new FlowPane(8, 8, addFiles, addFolder, recursive, searchByContent, openCollections);
    }

    private void showCollections() {
        if (canImport()) {
            var dialog = new FolderCollectionsDialog(window, messages, folderCollections, List.copyOf(folders),
                    recursive.isSelected(), searchByContent.isSelected(), hasUnsavedDraft());
            dialog.show().ifPresent(this::openCollection);
            openCollections.requestFocus();
        }
    }

    private void openCollection(FolderCollection collection) {
        draftPreview.discard();
        rows.clear();
        clearDraftInputs();
        folders.addAll(collection.folders());
        openingCollection = true;
        try {
            recursive.setSelected(collection.recursive());
            searchByContent.setSelected(collection.contentSearch());
        } finally {
            openingCollection = false;
        }
        schedulePreview(true, true);
    }

    private FlowPane tableControls() {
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
            clearDraftInputs();
            schedulePreview(true);
        });
        refresh.setText(messages.text("batch.refresh"));
        refresh.setId("batch-refresh");
        refresh.setOnAction(event -> schedulePreview(true, true));
        editRows.setText(messages.text("batch.selection.edit"));
        editRows.setId("batch-selection-settings");
        editRows.disableProperty().bind(remove.disableProperty());
        editRows.setOnAction(event -> editSelectedRows());
        verifiedActions.setId("batch-verified-actions");
        String verifiedLabel = messages.text("batch.verified.actions");
        verifiedActions.setText(verifiedLabel);
        verifiedActions.setAccessibleText(verifiedLabel);
        String verifiedHelp = messages.text("batch.verified.actionHelp");
        verifiedActions.setAccessibleHelp(verifiedHelp);
        verifiedActions.setTooltip(new Tooltip(verifiedHelp));
        excludeVerified.setId("batch-exclude-verified");
        excludeVerified.setText(messages.text("batch.verified.exclude"));
        excludeVerified.setOnAction(event -> updateVerifiedExclusions(true));
        includeVerified.setId("batch-include-verified");
        includeVerified.setText(messages.text("batch.verified.include"));
        includeVerified.setOnAction(event -> updateVerifiedExclusions(false));
        verifiedActions.getItems().setAll(excludeVerified, includeVerified);
        return new FlowPane(8, 8, remove, editRows, clear, refresh, verifiedActions);
    }

    private void updateVerifiedExclusions(boolean exclude) {
        if (!canEditDraft()) {
            return;
        }
        var selected = draftPreview.current().map(this::selectedVerifiedOutputs).orElse(List.of());
        boolean changed = exclude ? excludedVerifiedOutputs.addAll(selected) : excludedVerifiedOutputs.removeAll(selected);
        if (changed) {
            schedulePreview(true);
            rows.control().requestFocus();
        }
    }

    private List<Path> selectedVerifiedOutputs(ImportResult preview) {
        var entries = preview.plan().entries();
        return rows.selectedPlanPositions().stream().filter(index -> index < entries.size()).map(entries::get)
                .filter(row -> row.problem().filter(problem -> problem == BatchPlan.Problem.DUPLICATE_SOURCE).isEmpty())
                .map(BatchPlan.Entry::source).filter(preview.verifiedOutputs()::contains).toList();
    }

    private void editSelectedRows() {
        var selected = rows.selectedSources().stream().distinct().toList();
        var preview = draftPreview.current().orElse(null);
        if (!canEditDraft() || preview == null || selected.isEmpty()) {
            return;
        }
        var options = selected.stream().map(source -> rowOptions.getOrDefault(source, BatchRequest.RowOptions.INHERITED))
                .toList();
        var edit = new RowOptionsDialog(window, messages, batchFiles).show(options, batch.supportedTargets(),
                preview.defaultRecipe(), settings.outputDirectory(), settings.nameTemplate(), settings.suffix());
        if (edit.isPresent() && edit.orElseThrow().applyTo(rowOptions, selected)) {
            schedulePreview(true);
        }
        rows.control().requestFocus();
    }

    private void removeSelectedImports() {
        var preview = draftPreview.current().orElse(null);
        if (!canEditDraft() || preview == null) {
            return;
        }
        BatchPlan plan = preview.plan();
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
        removedSources.forEach(rowOptions::remove);
        if (!folders.isEmpty()) {
            excludedSources.addAll(removedSources);
        }
        excludedOccurrences.removeIf(occurrence -> removedSources.contains(occurrence.source()));
        schedulePreview(true);
    }

    private VBox runControls() {
        start.setId("batch-start");
        start.setText(messages.text("batch.start"));
        start.getStyleClass().add("primary-action");
        start.setOnAction(event -> startBatch());
        analyze.setId("batch-analyze");
        analyze.setText(messages.text("analysis.run"));
        analyze.setOnAction(event -> analyzeBatch());
        cancel.setId("batch-cancel");
        cancel.setOnAction(event -> interruptImmediately());
        finishCurrent.setId("batch-stop-after-current");
        finishCurrent.setText(messages.text("batch.stopAfterCurrent"));
        finishCurrent.setAccessibleHelp(messages.text("batch.stopAfterCurrentHelp"));
        finishCurrent.setTooltip(new Tooltip(messages.text("batch.stopAfterCurrentHelp")));
        finishCurrent.setOnAction(event -> stopAfterCurrent());
        cancelImport.setId("batch-import-cancel");
        cancelImport.setText(messages.text("batch.import.cancel"));
        cancelImport.setOnAction(event -> cancelPreview());
        resume.setText(messages.text("batch.resume"));
        resume.setId("batch-resume");
        resume.getStyleClass().add("primary-action");
        resume.setOnAction(event -> resumeBatch());
        reload.setText(messages.text("batch.reload"));
        reload.setId("batch-reload");
        reload.setAccessibleHelp(messages.text("batch.refreshSavedHelp"));
        reload.setOnAction(event -> loadSavedBatch(""));
        List.of(cancelImport, finishCurrent, cancel, reload, resume, analyze, start)
                .forEach(button -> button.setMinWidth(Region.USE_PREF_SIZE));
        awakeControls.preference().setOnAction(event -> saveSleepPreference());
        var controls = new FlowPane(10, 6, awakeControls.preference(), cancelImport, finishCurrent, cancel,
                reload, resume, analyze, start);
        controls.setAlignment(Pos.CENTER_RIGHT);
        phaseProgress.setId("batch-phase-progress");
        phaseProgress.setMaxWidth(Double.MAX_VALUE);
        phaseProgress.setAccessibleText(messages.text("batch.progress.accessible"));
        return new VBox(6, phaseProgress, feedback.controls(window, messages, draftPreview::workspaceReport),
                awakeControls.status(), controls);
    }

    private void saveSleepPreference() {
        var preference = awakeControls.preference();
        boolean enabled = preference.isSelected();
        boolean restoreFocus = preference.isFocused();
        startOperation(background(() -> {
            sleepPreference.save(enabled);
            return null;
        }), ignored -> {
            if (restoreFocus) {
                preference.requestFocus();
            }
        }, failure -> {
            awakeControls.preferenceUnavailable();
            if (restoreFocus) {
                preference.requestFocus();
            }
        });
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
        }, failure -> importProblem.setText(messages.text("batch.previewError")));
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
            startOperation(background(() -> SelectLut.fromFile(path, batchFiles)), treatment -> {
                if (!settings.videoTreatment().equals(treatment)) {
                    settings.setVideoTreatment(treatment);
                    schedulePreview(true);
                }
            }, failure -> importProblem.setText(messages.lutError(failure)));
        });
    }

    private void schedulePreview(boolean clearProblem) {
        schedulePreview(clearProblem, false);
    }

    private void schedulePreview(boolean clearProblem, boolean refreshInventory) {
        if (openingCollection || (!canEditDraft() && !runningAnalysis)) {
            return;
        }
        var previous = draftPreview.current();
        importSummary.setText("");
        if (clearProblem) {
            importProblem.setText("");
        }
        if (!hasDraftInputs()) {
            draftPreview.discard();
            rows.clear();
            feedback.setText("");
        } else {
            draftPreview.schedule(previewRequest(), refreshInventory);
            if (rows.hasEstimates()) {
                previous.ifPresent(this::showDraftRows);
            }
            feedback.setText(messages.text("batch.planning"));
        }
        refreshActions();
    }

    private BatchRequest previewRequest() {
        return new BatchRequest(files, folders.stream()
                .map(directory -> new BatchRequest.Folder(directory, recursive.isSelected())).toList(),
                settings.outputDirectory(), settings.preserveStructure(), settings.suffix(), excludedSources,
                settings.nameTemplate(), new BatchRecipe(settings.target(), settings.audioMode(), settings.videoTreatment()),
                excludedOccurrences, rowOptions, searchByContent.isSelected() && retryDraft == null,
                excludedVerifiedOutputs);
    }

    private void previewStarted() {
        phaseProgress.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        refreshActions();
    }

    private void showPreview(ImportResult result) {
        excludedVerifiedOutputs.retainAll(result.verifiedOutputs());
        importSummary.setText(messages.importSummary(result));
        showDraftRows(result);
        if (retryDraft != null && !rows.hasSelection()) {
            rows.focusResults();
        }
        feedback.setText(messages.batchPreview(result.plan()));
        refreshActions();
    }

    private void showDraftRows(ImportResult preview) {
        rows.show(preview.plan(), preview.defaultRecipe(), preview.discovery(), preview.verifiedOutputs(),
                excludedVerifiedOutputs);
    }

    private void previewFailed() {
        rows.clear();
        importProblem.setText(messages.text("batch.previewError"));
        feedback.setText("");
        refreshActions();
    }

    private void cancelPreview() {
        draftPreview.discard();
        rows.clear();
        feedback.setText(messages.text("batch.import.cancelled"));
        refreshActions();
        refresh.requestFocus();
    }

    private void startBatch() {
        if (!canEditDraft()) {
            return;
        }
        var approved = draftPreview.approve().orElse(null);
        if (approved == null) {
            return;
        }
        var plan = approved.plan();
        var recipe = approved.defaultRecipe();
        var retry = retryDraft;
        rows.showSaved(plan, List.of(), List.of(), recipe);
        runBatch(plan, List.of(), (updates, control) -> {
            if (retry == null) {
                batch.start(plan, recipe.targetVmaf(), recipe.audioMode(), recipe.videoTreatment(), updates, control);
            } else {
                batch.startRetry(retry, plan, recipe.targetVmaf(), recipe.audioMode(), recipe.videoTreatment(), updates, control);
            }
        });
    }

    private void analyzeBatch() {
        if (!canEditDraft()) {
            return;
        }
        var analysis = draftPreview.beginAnalysis().orElse(null);
        if (analysis == null) {
            return;
        }
        var preview = analysis.preview();
        var plan = preview.plan();
        var recipe = preview.defaultRecipe();
        boolean stayAwake = awakeControls.preference().isSelected();
        runningAnalysis = true;
        if (rows.hasEstimates()) {
            showDraftRows(preview);
        }
        phaseProgress.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        cancel.setDisable(false);
        feedback.setText(messages.text("analysis.starting"));
        importProblem.setText("");

        var task = new Task<Report>() {
            @Override
            protected Report call() throws Exception {
                return duringVideoWork(stayAwake, () -> analyzer.analyzeWithWorkspace(plan, recipe, index -> {
                    Path source = plan.entries().get(index).source();
                    updateMessage(messages.format("analysis.progress", source.getFileName().toString()));
                }));
            }
        };
        task.messageProperty().addListener((property, previous, message) -> {
            if (draftPreview.isAnalyzing(analysis) && !message.isBlank()) {
                feedback.setText(message);
            }
        });
        startOperation(task, report -> {
            if (acceptAnalysis(analysis, Optional.of(report.workspace()))) {
                rows.showEstimates(report.estimates());
                feedback.setText(messages.analysisSummary(report.estimates()));
                rows.focusResults();
            }
        }, failure -> {
            if (acceptAnalysis(analysis, Optional.empty())) {
                if (failure instanceof InterruptedException) {
                    showAnalysisCancelled();
                } else {
                    feedback.setText(messages.batchPreview(plan));
                    importProblem.setText(messages.analysisError(failure));
                }
            }
        });
    }

    private boolean acceptAnalysis(Analysis analysis, Optional<BatchWorkspaceReport> report) {
        var outcome = draftPreview.finishAnalysis(analysis, report);
        if (outcome == AnalysisOutcome.OBSOLETE) {
            return false;
        }
        refreshActions();
        if (outcome == AnalysisOutcome.CANCELLED) {
            showAnalysisCancelled();
        }
        return outcome == AnalysisOutcome.CURRENT;
    }

    private void showAnalysisCancelled() {
        feedback.setText(messages.text("analysis.cancelled"));
        analyze.requestFocus();
    }

    private void resumeBatch() {
        Snapshot snapshot = savedBatch;
        if (snapshot != null && snapshot.resumable()) {
            runBatch(snapshot.plan(), snapshot.updates(), (updates, control) ->
                    batch.resume(snapshot.id(), updates, control));
        }
    }

    private void runBatch(BatchPlan plan, List<Update> previous, BatchRun.Work work) {
        boolean stayAwake = awakeControls.preference().isSelected();
        runningBatch = true;
        finishRequested = false;
        closeAfterRun = false;
        resultControls.resetFilter();
        phaseProgress.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        cancel.setDisable(false);
        feedback.setText(messages.text("batch.starting"));
        importProblem.setText("");

        var run = new BatchRun(plan, previous, messages, update -> {
            if (rows.update(update)) {
                refreshQueueControls();
            }
        }, progress -> {
            if (!cancel.isDisabled()) {
                feedback.setText(finishRequested
                        ? messages.format("batch.finishingProgress", progress.text()) : progress.text());
                phaseProgress.setProgress(progress.fraction().orElse(ProgressBar.INDETERMINATE_PROGRESS));
            }
        }, order -> {
            rows.showExecutionOrder(order);
            refreshQueueControls();
        });
        activeRun = run;
        startOperation(run.start((updates, control) -> duringVideoWork(stayAwake, () -> {
            work.run(updates, control);
            return null;
        })), done -> {
            if (!finishBatchUi(run, null)) {
                loadSavedBatch("");
            }
        }, failure -> {
            if (finishBatchUi(run, failure)) {
                return;
            }
            if (retryDraft != null && failure instanceof BatchActionException) {
                schedulePreview(false);
                importProblem.setText(messages.batchActionError(failure));
            } else {
                loadSavedBatch(messages.queueError(failure));
            }
        });
    }

    private <T> T duringVideoWork(boolean stayAwake, KeepAwake.Work<T> work) throws Exception {
        Thread worker = Thread.currentThread();
        return keepAwake.during(stayAwake, messages.text("awake.reason"), work, state -> Platform.runLater(() -> {
            if (operation == worker) {
                awakeControls.show(state);
            }
        }));
    }

    private boolean finishBatchUi(BatchRun run, Throwable failure) {
        run.finish();
        activeRun = null;
        if (closeAfterRun && (failure == null || failure instanceof InterruptedException)) {
            window.hide();
            return true;
        }
        closeAfterRun = false;
        return false;
    }

    private void stopAfterCurrent() {
        if (activeRun == null || finishRequested) {
            return;
        }
        activeRun.control().finishAfterCurrent();
        finishRequested = true;
        finishCurrent.setDisable(true);
        feedback.setText(messages.text("batch.finishing"));
        refreshQueueControls();
        rows.control().requestFocus();
    }

    private void interruptImmediately() {
        cancel.setDisable(true);
        finishCurrent.setDisable(true);
        if (!runningAnalysis) {
            feedback.setText(messages.text("batch.cancelling"));
        } else if (draftPreview.cancelAnalysis()) {
            feedback.setText(messages.text("analysis.cancelling"));
        }
        refreshQueueControls();
        interruptOperation();
    }

    private void requestClose(WindowEvent event) {
        if (!runningBatch) {
            return;
        }
        event.consume();
        if (closeAfterRun) {
            return;
        }
        if (cancel.isDisabled()) {
            closeAfterRun = true;
            return;
        }
        var choice = dialogs.closeDuringBatch();
        if (choice == BatchDialogs.CloseDuringBatch.KEEP_OPEN) {
            return;
        }
        if (!runningBatch) {
            window.hide();
            return;
        }
        closeAfterRun = true;
        if (choice == BatchDialogs.CloseDuringBatch.FINISH_CURRENT) {
            stopAfterCurrent();
        } else {
            interruptImmediately();
        }
    }

    private void moveWaitingRow(Move direction) {
        if (!rows.canMoveWaiting(direction)) {
            return;
        }
        if (runningBatch && activeRun != null) {
            rows.selectedWaitingIndex().ifPresent(index -> activeRun.control().movePending(index, direction));
        } else if (savedBatch != null && rows.selectedResults().size() == 1) {
            UUID batchId = savedBatch.id();
            UUID rowId = rows.selectedResults().getFirst().id();
            startOperation(background(() -> batch.movePending(batchId, rowId, direction)), order -> {
                rows.showExecutionOrder(order);
                feedback.setText(messages.text("batch.queue.changed"));
                refreshQueueControls();
            }, failure -> loadSavedBatch(messages.batchActionError(failure)));
        }
    }

    private void loadSavedBatch(String previousError) {
        if (!window.isShowing()) {
            return;
        }
        draftPreview.discard();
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
        rows.showSaved(snapshot.plan(), snapshot.updates(), snapshot.rowIds(),
                new BatchRecipe(snapshot.targetVmaf(), snapshot.audioMode(), snapshot.videoTreatment()));
        rows.showExecutionOrder(snapshot.resumable() ? snapshot.executionOrder() : List.of());
        savedSummary.setText(messages.savedBatchSettings(snapshot));
        batchResults.show(BatchReport.from(snapshot));
        feedback.setText(snapshot.resumable() ? messages.text("batch.queue.paused") : "");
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
        return savedBatch == null && hasDraftInputs();
    }

    private boolean hasDraftInputs() {
        return !files.isEmpty() || !folders.isEmpty();
    }

    private void showRetryDraft(RetryDraft retry) {
        draftPreview.discard();
        savedBehindDraft |= savedBatch != null;
        savedBatch = null;
        retryDraft = retry;
        queueAvailable = true;
        rows.clear();
        clearDraftInputs();
        files.addAll(retry.sources());
        retry.recipes().forEach((source, recipe) -> rowOptions.put(source, new BatchRequest.RowOptions(recipe)));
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
        clearDraftInputs();
        schedulePreview(true);
        addFiles.requestFocus();
    }

    private void clearDraftInputs() {
        files.clear();
        folders.clear();
        excludedSources.clear();
        excludedOccurrences.clear();
        excludedVerifiedOutputs.clear();
        rowOptions.clear();
    }

    private void exportFile(Optional<Callable<String>> chosenExport) {
        chosenExport.ifPresent(export -> {
            importProblem.setText("");
            startOperation(background(export), feedback::setText, failure -> {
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
            configuredLanguage = Optional.empty();
            awakeControls.preference().setSelected(false);
            resetDraft();
            importProblem.setText("");
            feedback.setText(messages.text("batch.data.purged"));
        }, failure -> importProblem.setText(messages.queueError(failure)));
    }

    private void chooseLanguage() {
        LanguageDialog.choose(window, messages, configuredLanguage)
                .map(LanguageDialog.Choice::language)
                .filter(language -> !language.equals(configuredLanguage))
                .ifPresent(language -> startOperation(background(() -> {
                    languagePreferences.save(language);
                    return language;
                }), saved -> {
                    configuredLanguage = saved;
                    importProblem.setText("");
                    feedback.setText(messages.text("language.saved"));
                }, failure -> importProblem.setText(messages.text("language.saveFailed"))));
    }

    private void inspectVideo() {
        var chooser = new FileChooser();
        chooser.setTitle(messages.text("dialog.chooseVideo"));
        File file = chooser.showOpenDialog(window);
        if (file != null) {
            runDiagnostic(messages.format("status.inspecting", file.getName()),
                    () -> file.getName() + "\n\n" + messages.videoInformation(inspector.inspect(file.toPath())),
                    messages::inspectionError, dialogs::showInspectionReport);
        }
    }

    private void showAbout() {
        String details = messages.about(System.getProperty("slimdeo.version", messages.text("help.developmentVersion")),
                Optional.ofNullable(System.getProperty("slimdeo.source.revision")), System.getProperty("java.runtime.version", ""),
                System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
        runDiagnostic(messages.text("status.checkingTools"), () -> details + "\n\n" + messages.toolsStatus(toolsProbe.inspect()),
                error -> details + "\n\n" + messages.toolsError(error), report -> dialogs.showReport("help.about", report));
    }

    private void runDiagnostic(String status, Callable<String> diagnostic, Function<Throwable, String> describeError,
                               Consumer<String> showReport) {
        String previousStatus = feedback.getText();
        Node previousFocus = window.getScene().getFocusOwner();
        Consumer<String> complete = report -> {
            if (status.equals(feedback.getText())) {
                feedback.setText(previousStatus);
            }
            Optional.ofNullable(previousFocus).ifPresent(Node::requestFocus);
            showReport.accept(report);
        };
        feedback.setText(status);
        startOperation(background(diagnostic), complete, failure -> complete.accept(describeError.apply(failure)));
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
        awakeControls.show(KeepAwake.Status.INACTIVE);
        refreshActions();
    }

    private void refreshActions() {
        boolean busy = operation != null;
        boolean hasInputs = hasDraftInputs();
        boolean drafting = savedBatch == null && !runningBatch;
        boolean reviewing = queueAvailable && savedBatch != null && !runningBatch;
        boolean editable = canEditDraft();
        var preview = draftPreview.current();
        awakeControls.preference().setDisable(busy);
        editor.setDisable(busy);
        draftControls.setDisable(!queueAvailable);
        show(draftControls, drafting);
        show(importNotice, drafting && preview.isPresent() && !importSummary.getText().isEmpty());
        show(importDetails, preview.filter(result -> !result.issues().isEmpty()).isPresent());
        show(imports, retryDraft == null);
        show(retryControls, retryDraft != null);
        leaveRetry.setText(messages.text(savedBehindDraft ? "batch.retry.back" : "batch.retry.cancel"));
        show(savedControls, savedBatch != null);
        show(originBatch, savedBatch != null && savedBatch.retryOf().isPresent());
        show(batchResults.control(), reviewing);
        show(resultControls.control(), reviewing);
        remove.setDisable(!editable || preview.isEmpty() || !rows.hasSelection());
        var verifiedSelection = editable ? preview.map(this::selectedVerifiedOutputs).orElse(List.of()) : List.<Path>of();
        excludeVerified.setDisable(verifiedSelection.stream().allMatch(excludedVerifiedOutputs::contains));
        includeVerified.setDisable(verifiedSelection.stream().noneMatch(excludedVerifiedOutputs::contains));
        verifiedActions.setDisable(excludeVerified.isDisable() && includeVerified.isDisable());
        clear.setDisable(!hasInputs);
        refresh.setDisable(!hasInputs);
        start.setDisable(!editable || !draftPreview.canApprove());
        show(start, drafting && queueAvailable);
        analyze.setDisable(!editable || !draftPreview.canAnalyze());
        show(analyze, drafting && queueAvailable && !runningAnalysis);
        feedback.showDiskSpace(editable, draftPreview.workspaceReport());
        cancel.setText(messages.text(runningAnalysis ? "analysis.cancel" : "batch.cancel"));
        show(cancel, runningBatch || runningAnalysis);
        show(finishCurrent, runningBatch);
        finishCurrent.setDisable(!runningBatch || finishRequested || cancel.isDisabled());
        boolean previewInProgress = draftPreview.isRunning();
        show(cancelImport, previewInProgress);
        show(phaseProgress, runningBatch || runningAnalysis || previewInProgress);
        phaseProgress.setAccessibleText(messages.text(!previewInProgress ? "batch.progress.accessible"
                : "batch.import.accessible"));
        show(resume, !runningBatch && savedBatch != null && savedBatch.resumable());
        resume.setDisable(busy || !queueAvailable);
        newBatch.setDisable(!queueAvailable);
        boolean treated = savedBatch != null && savedBatch.videoTreatment().lut().isPresent();
        resultControls.refresh(busy || !reviewing, reviewing && !savedBatch.resumable(), treated,
                Optional.ofNullable(savedBatch));
        reload.setText(messages.text(queueAvailable ? "batch.refreshSaved" : "batch.reload"));
        show(reload, !busy && !runningBatch && (!queueAvailable || savedBatch != null));
        refreshQueueControls();
    }

    private void refreshQueueControls() {
        boolean available = (runningBatch || queueAvailable && savedBatch != null && savedBatch.resumable())
                && rows.canReorder();
        show(queueControls, available);
        queueLabel.setText(messages.text(runningBatch ? "batch.queue.active" : "batch.queue.label"));
        boolean enabled = available && (runningBatch ? !finishRequested && !cancel.isDisabled() : operation == null);
        moveEarlier.setDisable(!enabled || !rows.canMoveWaiting(Move.EARLIER));
        moveLater.setDisable(!enabled || !rows.canMoveWaiting(Move.LATER));
    }

    private boolean canEditDraft() {
        return operation == null && queueAvailable && savedBatch == null && !runningBatch && !runningAnalysis;
    }

    private boolean canImport() {
        return canEditDraft() && retryDraft == null;
    }

    private static void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    public void cancelOperation() {
        draftPreview.discard();
        interruptOperation();
    }

    private void interruptOperation() {
        if (operation != null) {
            // Let the worker clean up and deliver any publication already completed.
            operation.interrupt();
        }
    }

}
