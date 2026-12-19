// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.nio.file.FileAlreadyExistsException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Window;
import javafx.util.StringConverter;
import cernunos.slimdeo.application.batch.BatchHistory.Entry;
import cernunos.slimdeo.application.batch.DurableAv1Batch;
import cernunos.slimdeo.application.batch.DurableAv1Batch.RetryDraft;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.conversion.PassagePreview;
import cernunos.slimdeo.domain.conversion.BatchRecipe;

/** Browses archived reports without replacing the active batch or an unsaved draft. */
final class BatchHistoryDialog {
    private final Messages messages;
    private final DurableAv1Batch batch;
    private final PassagePreview preview;
    private final BooleanSupplier replaceDraft;
    private final Consumer<RetryDraft> showRetryDraft;
    private final boolean allowRetry;
    private final Dialog<Void> dialog = new Dialog<>();
    private final TableView<Entry> history = new TableView<>();
    private final TextField search = new TextField();
    private final ChoiceBox<BatchHistoryFilter> filter = new ChoiceBox<>();
    private final Label status = new Label();
    private final Button open = new Button();
    private final Button delete = new Button();
    private final Button refresh = new Button();
    private final VBox screen = new VBox(10);
    private final VBox list;
    private final VBox report;
    private final Label reportSettings = new Label();
    private final Button origin = new Button();
    private final BatchTable reportRows;
    private final BatchResults reportResults;
    private final BatchResultControls reportActions;
    private final ObservableList<Entry> archived = FXCollections.observableArrayList();
    private final FilteredList<Entry> entries = new FilteredList<>(archived);
    private Task<?> operation;
    private Snapshot displayed;

    BatchHistoryDialog(Window owner, Messages messages, DurableAv1Batch batch, PassagePreview preview,
                       boolean allowRetry, BooleanSupplier replaceDraft, Consumer<RetryDraft> showRetryDraft,
                       OriginalsDialog originals) {
        this.messages = messages;
        this.batch = batch;
        this.preview = preview;
        this.allowRetry = allowRetry;
        this.replaceDraft = replaceDraft;
        this.showRetryDraft = showRetryDraft;
        reportRows = new BatchTable(messages);
        reportResults = new BatchResults(messages);
        reportActions = new BatchResultControls(messages, reportRows, originals,
                id -> fileAction(id, batch::openSource),
                id -> fileAction(id, batch::openPublished),
                id -> fileAction(id, batch::showDestinationFolder),
                this::prepareRetry, this::comparePassage, this::clipboardStatus, this::exportBatchReport);
        dialog.initOwner(owner);
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.setTitle(messages.text("batch.history.title"));
        dialog.setResizable(true);
        var pane = dialog.getDialogPane();
        pane.setId("batch-history");
        pane.getStyleClass().add("slimdeo");
        pane.getStylesheets().add(BatchHistoryDialog.class.getResource("/slimdeo.css").toExternalForm());
        pane.setPrefSize(Math.clamp(owner.getWidth() - 32, 690, 920), Math.clamp(owner.getHeight() - 54, 530, 700));
        pane.setContent(new VBox(10, screen, status));
        VBox.setVgrow(screen, Priority.ALWAYS);
        status.setId("batch-history-status");
        status.setWrapText(true);
        status.managedProperty().bind(status.visibleProperty());
        status.visibleProperty().bind(status.textProperty().isNotEmpty());
        pane.getButtonTypes().add(new ButtonType(messages.text("passage.close"), ButtonBar.ButtonData.CANCEL_CLOSE));
        dialog.setOnHidden(event -> {
            if (operation != null) {
                operation.cancel(true);
                operation = null;
            }
        });
        list = listPanel();
        report = reportPanel();
        showList();
    }

    void show(Optional<UUID> initialReport) {
        dialog.setOnShown(event -> loadHistory(initialReport));
        dialog.show();
    }

    private VBox listPanel() {
        var filterLabel = new Label(messages.text("batch.filter.label"));
        filterLabel.setLabelFor(filter);
        filter.setId("batch-history-filter");
        filter.getItems().setAll(BatchHistoryFilter.values());
        filter.setConverter(new StringConverter<>() {
            @Override
            public String toString(BatchHistoryFilter value) {
                return value == null ? "" : messages.text("batch.filter." + value.name());
            }

            @Override
            public BatchHistoryFilter fromString(String value) {
                throw new UnsupportedOperationException("The choice is read-only");
            }
        });
        filter.getSelectionModel().selectFirst();
        filter.valueProperty().addListener((property, previous, next) -> applyFilter());
        search.setId("batch-history-search");
        search.setPromptText(messages.text("batch.history.search"));
        search.setAccessibleText(messages.text("batch.history.search"));
        search.textProperty().addListener((property, previous, next) -> applyFilter());
        var searchLabel = new Label(messages.text("batch.history.searchLabel"));
        searchLabel.setLabelFor(search);
        HBox.setHgrow(search, Priority.ALWAYS);
        var filters = new HBox(8, searchLabel, search, filterLabel, filter);
        filters.setAlignment(Pos.CENTER_LEFT);

        history.setId("batch-history-list");
        history.setAccessibleText(messages.text("batch.history.title"));
        history.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        history.setPlaceholder(new Label(messages.text("batch.history.empty")));
        var sorted = new SortedList<>(entries);
        sorted.comparatorProperty().bind(history.comparatorProperty());
        history.setItems(sorted);
        TableColumn<Entry, Instant> date = column("batch.history.date", 148, 105, Entry::archivedAt);
        date.setCellFactory(ignored -> new TableCell<>() {
            @Override
            protected void updateItem(Instant time, boolean empty) {
                super.updateItem(time, empty);
                setText(empty || time == null ? null : messages.archiveDate(time));
            }
        });
        var videos = column("batch.history.videos", 230, 110, messages::archivedVideos);
        var target = column("batch.history.target", 82, 75, Entry::targetVmaf);
        var result = column("batch.history.result", 250, 145, messages::archivedDecisions);
        result.setSortable(false);
        result.setCellFactory(ignored -> new TableCell<>() {
            @Override
            protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                setText(empty ? null : text);
                setTooltip(empty || text == null ? null : new Tooltip(text));
            }
        });
        history.getColumns().setAll(List.of(date, videos, target, result));
        date.setSortType(TableColumn.SortType.DESCENDING);
        history.getSortOrder().setAll(List.of(date));
        history.setRowFactory(ignored -> {
            var row = new TableRow<Entry>();
            row.setOnMouseClicked(event -> {
                if (!row.isEmpty() && event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2) {
                    open.fire();
                }
            });
            return row;
        });
        history.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER && !open.isDisabled()) {
                open.fire();
                event.consume();
            }
        });
        history.getSelectionModel().selectedItemProperty().addListener((property, previous, next) -> updateButtons());

        open.setId("batch-history-open");
        open.setText(messages.text("batch.history.open"));
        open.getStyleClass().add("primary-action");
        open.setOnAction(event -> selectedReport().ifPresent(entry -> loadReport(entry.id())));
        delete.setId("batch-history-delete");
        delete.setText(messages.text("batch.history.deleteMenu"));
        delete.setOnAction(event -> selectedReport().ifPresent(this::deleteReport));
        var actions = new HBox(8, delete, open);
        actions.setAlignment(Pos.CENTER_RIGHT);
        var panel = new VBox(10, filters, history, actions);
        VBox.setVgrow(history, Priority.ALWAYS);
        return panel;
    }

    private VBox reportPanel() {
        var back = new Button(messages.text("batch.history.back"));
        back.setId("batch-history-back");
        back.setOnAction(event -> showList());
        origin.setId("batch-history-report-origin");
        origin.setText(messages.text("batch.history.origin"));
        origin.managedProperty().bind(origin.visibleProperty());
        origin.setOnAction(event -> displayed.retryOf().ifPresent(this::loadReport));
        refresh.setId("batch-history-refresh");
        refresh.setText(messages.text("batch.refreshSaved"));
        refresh.setOnAction(event -> loadReport(displayed.id()));
        var spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        var buttons = new HBox(8, back, spacer, origin, refresh);
        reportSettings.setWrapText(true);
        reportSettings.getStyleClass().add("saved-batch");
        reportSettings.setMaxWidth(Double.MAX_VALUE);
        var label = new Label(messages.text("batch.details"));
        label.getStyleClass().add("detail-title");
        label.setLabelFor(reportRows.details());
        reportRows.details().setMinHeight(108);
        reportRows.details().setPrefHeight(118);
        var panel = new VBox(8, buttons, reportSettings, reportResults.control(), reportActions.control(),
                reportRows.control(), label, reportRows.details());
        VBox.setVgrow(reportRows.control(), Priority.ALWAYS);
        reportRows.onSelectionChanged(this::updateButtons);
        return panel;
    }

    private void loadHistory(Optional<UUID> initialReport) {
        run("batch.history.loading", batch::history, saved -> {
            archived.setAll(saved);
            applyFilter();
            if (initialReport.isPresent()) {
                loadReport(initialReport.orElseThrow());
            } else {
                search.requestFocus();
            }
        });
    }

    private void loadReport(UUID id) {
        run("batch.restoring", () -> batch.restoreArchived(id), snapshot -> {
            if (displayed == null || !displayed.id().equals(id)) {
                reportActions.resetFilter();
            }
            displayed = snapshot;
            reportRows.showSaved(snapshot.plan(), snapshot.updates(), snapshot.rowIds(),
                    new BatchRecipe(snapshot.targetVmaf(), snapshot.audioMode(), snapshot.videoTreatment()));
            reportResults.show(snapshot.outcome());
            reportSettings.setText(messages.archivedBatchSettings(snapshot));
            origin.setVisible(snapshot.retryOf().isPresent());
            screen.getChildren().setAll(report);
            VBox.setVgrow(report, Priority.ALWAYS);
            reportRows.control().requestFocus();
        });
    }

    private void showList() {
        if (operation != null) {
            return;
        }
        displayed = null;
        screen.getChildren().setAll(list);
        VBox.setVgrow(list, Priority.ALWAYS);
        status.setText("");
        history.requestFocus();
        updateButtons();
    }

    private void applyFilter() {
        var previous = selectedReport().map(Entry::id);
        history.getSelectionModel().clearSelection();
        var kind = filter.getValue();
        var query = search.getText();
        entries.setPredicate(entry -> kind == null || kind.includes(entry, query));
        history.setPlaceholder(new Label(messages.text(archived.isEmpty()
                ? "batch.history.empty" : "batch.history.noMatches")));
        history.getItems().stream().filter(entry -> previous.filter(entry.id()::equals).isPresent())
                .findFirst().ifPresent(history.getSelectionModel()::select);
        updateButtons();
    }

    private Optional<Entry> selectedReport() {
        return Optional.ofNullable(history.getSelectionModel().getSelectedItem());
    }

    private void deleteReport(Entry entry) {
        if (new BatchDialogs(dialogWindow(), messages).confirmDeleteHistory(messages.archiveLabel(entry))) {
            run("batch.history.deleting", () -> {
                batch.deleteArchived(entry.id());
                return batch.history();
            }, saved -> {
                archived.setAll(saved);
                applyFilter();
                status.setText(messages.text("batch.history.deleted"));
            });
        }
    }

    private void prepareRetry(List<UUID> ids) {
        if (replaceDraft.getAsBoolean() && !new BatchDialogs(dialogWindow(), messages).confirmReplaceDraft()) {
            return;
        }
        UUID reportId = displayed.id();
        run("batch.retry.preparing", () -> batch.prepareRetry(reportId, ids), retry -> {
            dialog.close();
            showRetryDraft.accept(retry);
        });
    }

    private void comparePassage() {
        var snapshot = displayed;
        reportRows.selectedPassage().ifPresent(selected -> new PassageDialog(dialogWindow(), messages)
                .show(selected.report(), () -> batch.comparePublished(snapshot.id(), selected.rowId(), preview,
                        PassagePreview.Position.MIDDLE)));
    }

    private void fileAction(UUID rowId, FileAction action) {
        UUID batchId = displayed.id();
        run("batch.action.checking", () -> {
            action.run(batchId, rowId);
            return null;
        }, ignored -> {});
    }

    @FunctionalInterface
    private interface FileAction {
        void run(UUID batchId, UUID rowId) throws Exception;
    }

    private void clipboardStatus(boolean copied) {
        status.setText(messages.text(copied ? "batch.action.copied" : "batch.action.copyFailed"));
    }

    private void exportBatchReport(UUID reportId) {
        if (operation != null) {
            return;
        }
        var dialogs = new BatchDialogs(dialogWindow(), messages);
        dialogs.chooseBatchReportExport(displayed, reportId, batch::exportDiagnosticReport)
                .ifPresent(export -> run("batch.report.exporting", export, status::setText, dialogs::reportExportError));
    }

    private <T> void run(String message, Callable<T> work, Consumer<T> success) {
        run(message, work, success, failure -> failure instanceof FileAlreadyExistsException
                ? messages.queueError(failure) : messages.batchHistoryError(failure));
    }

    private <T> void run(String message, Callable<T> work, Consumer<T> success, Function<Throwable, String> describeError) {
        if (operation != null) {
            return;
        }
        var task = new Task<T>() {
            @Override
            protected T call() throws Exception {
                return work.call();
            }
        };
        operation = task;
        status.setText(messages.text(message));
        updateButtons();
        task.setOnSucceeded(event -> {
            operation = null;
            status.setText("");
            success.accept(task.getValue());
            updateButtons();
        });
        task.setOnFailed(event -> {
            operation = null;
            status.setText(describeError.apply(task.getException()));
            updateButtons();
        });
        Thread.ofVirtual().name("slimdeo-batch-history").start(task);
    }

    private void updateButtons() {
        boolean busy = operation != null;
        boolean selected = selectedReport().isPresent();
        history.setDisable(busy);
        filter.setDisable(busy);
        search.setDisable(busy);
        open.setDisable(busy || !selected);
        delete.setDisable(busy || !selected);
        refresh.setDisable(busy);
        origin.setDisable(busy);
        reportActions.refresh(busy || displayed == null, allowRetry,
                displayed != null && displayed.videoTreatment().lut().isPresent(), Optional.ofNullable(displayed));
    }

    private Window dialogWindow() {
        return dialog.getDialogPane().getScene().getWindow();
    }

    private <T> TableColumn<Entry, T> column(String title, double width, double minimum, Function<Entry, T> value) {
        var column = new TableColumn<Entry, T>();
        column.setText(messages.text(title));
        column.setPrefWidth(width);
        column.setMinWidth(minimum);
        column.setReorderable(false);
        column.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(value.apply(cell.getValue())));
        return column;
    }
}
