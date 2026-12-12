// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import javafx.beans.Observable;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import io.github.cernunos.slimdeo.application.AnalyzeAv1Batch.Estimate;
import io.github.cernunos.slimdeo.application.Av1ConversionResult;
import io.github.cernunos.slimdeo.application.BatchFiles.PublishedOutputStatus;
import io.github.cernunos.slimdeo.application.BatchPlan;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.Update;
import io.github.cernunos.slimdeo.application.PassageReport;
import io.github.cernunos.slimdeo.exposition.javafx.BatchReport.Outcome;

/** Présente le plan affiché et les résultats des mêmes lignes pendant son exécution. */
final class BatchTable {
    private final Messages messages;
    private final TableView<Row> table = new TableView<>();
    private final ObservableList<Row> planRows = FXCollections.observableArrayList(
            row -> new Observable[] {row.outcome, row.status});
    private final FilteredList<Row> filteredRows = new FilteredList<>(planRows);
    private final TextArea details = new TextArea();
    private final TableColumn<Row, String> status;
    private final TableColumn<Row, String> analysisStatus;

    BatchTable(Messages messages) {
        this.messages = messages;
        table.setId("batch-table");
        table.setAccessibleText(messages.text("batch.table"));
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        var sorted = new SortedList<>(filteredRows);
        sorted.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sorted);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPrefHeight(260);
        var source = column("batch.source", 320, row -> new ReadOnlyStringWrapper(row.source()));
        var destination = column("batch.destination", 320, row -> new ReadOnlyStringWrapper(row.destination()));
        status = column("batch.destinationStatus", 150, row -> row.status);
        status.setMinWidth(130);
        status.setMaxWidth(165);
        analysisStatus = column("analysis.column", 208, row -> row.analysisStatus);
        analysisStatus.setMinWidth(150);
        analysisStatus.setVisible(false);
        table.getColumns().setAll(List.of(source, destination, status, analysisStatus));
        table.setPlaceholder(new Label(messages.text("batch.empty")));
        table.getSelectionModel().selectedItemProperty().addListener((property, previous, selected) -> {
            details.textProperty().unbind();
            if (selected == null) {
                details.clear();
            } else {
                details.textProperty().bind(selected.details);
            }
            details.setScrollTop(0);
            details.setScrollLeft(0);
        });

        details.setId("batch-details");
        details.setAccessibleText(messages.text("batch.details"));
        details.setEditable(false);
        details.setWrapText(true);
        details.setMinHeight(144);
        details.setPrefHeight(154);
    }

    TableView<?> control() {
        return table;
    }

    void focusResults() {
        table.requestFocus();
        if (!hasSelection() && !table.getItems().isEmpty()) {
            table.getSelectionModel().selectFirst();
        }
    }

    TextArea details() {
        return details;
    }

    List<Path> selectedSources() {
        return selectedRows().stream().map(row -> row.entry.source()).toList();
    }

    boolean hasSelection() {
        return !table.getSelectionModel().isEmpty();
    }

    Set<Integer> selectedPlanPositions() {
        return Set.copyOf(selectedRows().stream().map(row -> row.index).toList());
    }

    void onSelectionChanged(Runnable action) {
        table.getSelectionModel().getSelectedItems().addListener((ListChangeListener<Row>) change -> action.run());
    }

    List<SelectedRow> selectedResults() {
        return selectedRows().stream()
                .filter(row -> row.id.isPresent())
                .sorted(Comparator.comparingInt(row -> row.index))
                .map(row -> new SelectedRow(row.id.orElseThrow(), row.entry, row.outcome.get()))
                .toList();
    }

    record SelectedRow(UUID id, BatchPlan.Entry entry, Outcome outcome) {
    }

    Optional<SelectedPassage> selectedPassage() {
        var selected = selectedRows();
        if (selected.size() != 1) {
            return Optional.empty();
        }
        var row = selected.getFirst();
        return row.id.flatMap(id -> row.passage.map(report -> new SelectedPassage(id, report)));
    }

    record SelectedPassage(UUID rowId, PassageReport report) {
    }

    void filter(Optional<Outcome> outcome) {
        var selected = selectedRows();
        table.getSelectionModel().clearSelection();
        filteredRows.setPredicate(row -> outcome.isEmpty() || outcome.get() == row.outcome.get());
        table.setPlaceholder(new Label(messages.text(outcome.isPresent() ? "batch.filter.empty" : "batch.empty")));
        selected.stream().filter(table.getItems()::contains).forEach(table.getSelectionModel()::select);
    }

    private List<Row> selectedRows() {
        return table.getSelectionModel().getSelectedItems().stream().filter(Objects::nonNull).toList();
    }

    void show(BatchPlan plan) {
        filter(Optional.empty());
        show(plan, List.of(), List.of(), false);
    }

    private void show(BatchPlan plan, List<Update> updates, List<UUID> ids, boolean saved) {
        analysisStatus.setVisible(false);
        status.setText(messages.text(saved ? "batch.status" : "batch.destinationStatus"));
        Set<UUID> selectedIds = Set.copyOf(selectedResults().stream().map(SelectedRow::id).toList());
        Set<Path> selectedSources = ids.isEmpty() ? Set.copyOf(selectedSources()) : Set.of();
        table.getSelectionModel().clearSelection();
        var newRows = new ArrayList<Row>(plan.entries().size());
        for (int index = 0; index < plan.entries().size(); index++) {
            var id = ids.isEmpty() ? Optional.<UUID>empty() : Optional.of(ids.get(index));
            newRows.add(plannedRow(plan.entries().get(index), index, id, saved));
        }
        updates.forEach(update -> update(newRows.get(update.index()), update));
        planRows.setAll(newRows);
        table.getItems().stream().filter(row -> row.id.filter(selectedIds::contains).isPresent()
                || selectedSources.contains(row.entry.source())).forEach(table.getSelectionModel()::select);
        if (selectedIds.isEmpty() && !updates.isEmpty() && !hasSelection() && !table.getItems().isEmpty()) {
            table.getSelectionModel().selectFirst();
        }
    }

    void update(Update update) {
        update(planRows.get(update.index()), update);
    }

    private void update(Row row, Update update) {
        row.passage = update.outputStatus().filter(status -> status == PublishedOutputStatus.MATCHES)
                .flatMap(ignored -> update.result()).filter(Av1ConversionResult::published)
                .flatMap(Av1ConversionResult::passage);
        row.status.set(messages.batchStatus(update));
        row.describe(messages.batchUpdate(update));
        row.outcome.set(BatchReport.outcome(update));
    }

    void showSaved(BatchPlan plan, List<Update> updates) {
        showSaved(plan, updates, List.of());
    }

    void showSaved(BatchPlan plan, List<Update> updates, List<UUID> ids) {
        show(plan, updates, ids, true);
    }

    boolean hasEstimates() {
        return analysisStatus.isVisible();
    }

    void showEstimates(List<Estimate> estimates, int target) {
        for (Row row : planRows) {
            row.analysisStatus.set(messages.text("analysis.status.SKIPPED"));
        }
        for (Estimate estimate : estimates) {
            var row = planRows.get(estimate.index());
            row.analysisStatus.set(messages.analysisStatus(estimate));
            String analysis = messages.analysisDetails(estimate, target);
            String conflict = row.entry.problem().map(messages::batchProblem).orElse("");
            row.describe(conflict.isEmpty() ? analysis : conflict + "\n\n" + analysis);
        }
        analysisStatus.setVisible(!estimates.isEmpty());
        if (!estimates.isEmpty() && !hasSelection()) {
            int index = estimates.stream().filter(estimate -> estimate.analysis().isPresent())
                    .findFirst().orElse(estimates.getFirst()).index();
            var row = planRows.get(index);
            table.getSelectionModel().select(row);
            table.scrollTo(row);
        }
        details.setScrollTop(0);
        details.setScrollLeft(0);
    }

    private Row plannedRow(BatchPlan.Entry entry, int index, Optional<UUID> id, boolean saved) {
        var row = new Row(entry, index, id);
        if (saved && entry.ready()) {
            row.status.set(messages.text("batch.state.NOT_RUN"));
            row.describe("");
        } else if (saved) {
            row.status.set(messages.text("batch.blockedAtPreview"));
            row.describe(messages.format("batch.detail.blocked", messages.batchProblem(entry.problem().orElseThrow())));
        } else {
            row.status.set(entry.problem().map(this::plannedStatus)
                    .orElseGet(() -> messages.text("batch.destinationReady")));
            row.describe(entry.problem().map(messages::batchProblem).orElse(""));
        }
        return row;
    }

    private String plannedStatus(BatchPlan.Problem problem) {
        return switch (problem) {
            case DESTINATION_EXISTS, DUPLICATE_DESTINATION, DESTINATION_OVERLAP -> messages.text("batch.state.CONFLICT");
            case DUPLICATE_SOURCE -> messages.text("batch.duplicate");
            default -> messages.text("batch.blocked");
        };
    }

    private final class Row {
        private final BatchPlan.Entry entry;
        private final int index;
        private final Optional<UUID> id;
        private final ReadOnlyStringWrapper status = new ReadOnlyStringWrapper();
        private final ReadOnlyStringWrapper analysisStatus = new ReadOnlyStringWrapper();
        private final ReadOnlyStringWrapper details = new ReadOnlyStringWrapper();
        private final ReadOnlyObjectWrapper<Outcome> outcome;
        private Optional<PassageReport> passage = Optional.empty();

        private Row(BatchPlan.Entry entry, int index, Optional<UUID> id) {
            this.entry = entry;
            this.index = index;
            this.id = id;
            outcome = new ReadOnlyObjectWrapper<>(entry.ready() ? Outcome.INCOMPLETE : Outcome.BLOCKED);
        }

        private String source() {
            return entry.source().toString();
        }

        private String destination() {
            return entry.destination().map(Path::toString).orElse("");
        }

        private void describe(String description) {
            String paths = messages.format("batch.detail.source", source());
            if (entry.destination().isPresent()) {
                paths += "\n" + messages.format("batch.detail.destination", destination());
            }
            details.set(description.isEmpty() ? paths : description + "\n\n" + paths);
        }
    }

    private TableColumn<Row, String> column(String title, double width, Function<Row, ObservableValue<String>> value) {
        var column = new TableColumn<Row, String>(messages.text(title));
        column.setPrefWidth(width);
        column.setMinWidth(100);
        column.setReorderable(false);
        column.setCellValueFactory(cell -> value.apply(cell.getValue()));
        column.setCellFactory(ignored -> {
            var cell = new TableCell<Row, String>() {
                private final Tooltip tooltip = new Tooltip();

                @Override
                protected void updateItem(String item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty ? null : item);
                    if (empty || item == null || item.isEmpty()) {
                        setTooltip(null);
                    } else {
                        tooltip.setText(item);
                        setTooltip(tooltip);
                    }
                }
            };
            cell.setTextOverrun(OverrunStyle.LEADING_ELLIPSIS);
            return cell;
        });
        return column;
    }
}
