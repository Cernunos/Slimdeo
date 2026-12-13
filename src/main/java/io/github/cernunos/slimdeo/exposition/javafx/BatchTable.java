// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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
import io.github.cernunos.slimdeo.application.BatchRecipe;
import io.github.cernunos.slimdeo.application.BatchRunControl.Move;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.State;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.Update;
import io.github.cernunos.slimdeo.application.PassageReport;
import io.github.cernunos.slimdeo.application.PlanAv1Batch.ContentDiscovery;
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
    private final TableColumn<Row, String> verifiedOutput;
    private final TableColumn<Row, String> analysisStatus;
    private final TableColumn<Row, Integer> executionRank = new TableColumn<>();
    private Optional<Outcome> activeFilter = Optional.empty();
    private List<Integer> executionOrder = List.of();
    private long waitingCount;

    BatchTable(Messages messages) {
        this.messages = messages;
        table.setId("batch-table");
        table.setAccessibleText(messages.text("batch.table"));
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        var sorted = new SortedList<>(filteredRows);
        sorted.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sorted);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setMinHeight(76);
        table.setPrefHeight(260);
        var source = column("batch.source", 320, row -> new ReadOnlyStringWrapper(row.source()));
        var destination = column("batch.destination", 320, row -> new ReadOnlyStringWrapper(row.destination()));
        status = column("batch.destinationStatus", 150, row -> row.status);
        status.setMinWidth(130);
        status.setMaxWidth(165);
        verifiedOutput = column("batch.verified.column", 125,
                row -> new ReadOnlyStringWrapper(row.verifiedOutputLabel()));
        verifiedOutput.setId("batch-verified-output");
        verifiedOutput.setSortable(false);
        verifiedOutput.setVisible(false);
        analysisStatus = column("analysis.column", 208, row -> row.analysisStatus, true);
        analysisStatus.setId("batch-analysis");
        analysisStatus.setMinWidth(150);
        analysisStatus.setVisible(false);
        executionRank.setId("batch-execution-order");
        executionRank.setText(messages.text("batch.queue.order"));
        executionRank.setPrefWidth(84);
        executionRank.setMinWidth(66);
        executionRank.setMaxWidth(112);
        executionRank.setReorderable(false);
        executionRank.setVisible(false);
        executionRank.setCellValueFactory(cell -> cell.getValue().executionRank);
        table.getColumns().setAll(List.of(executionRank, source, destination, status, verifiedOutput, analysisStatus));
        table.setPlaceholder(new Label(messages.text("batch.empty")));
        table.getSelectionModel().selectedItemProperty().addListener((property, previous, selected) -> {
            details.textProperty().unbind();
            if (selected == null) {
                details.clear();
            } else {
                details.textProperty().bind(selected.description.map(selected::formatDetails));
            }
            details.setScrollTop(0);
            details.setScrollLeft(0);
        });

        details.setId("batch-details");
        details.setAccessibleText(messages.text("batch.details"));
        details.setEditable(false);
        details.setWrapText(true);
        details.setMinHeight(64);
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

    OptionalInt selectedWaitingIndex() {
        var selected = selectedRows();
        return selected.size() == 1 && selected.getFirst().waiting()
                ? OptionalInt.of(selected.getFirst().index) : OptionalInt.empty();
    }

    boolean canMoveWaiting(Move move) {
        var selection = selectedWaitingIndex();
        if (selection.isEmpty()) {
            return false;
        }
        int position = executionOrder.indexOf(selection.getAsInt());
        if (position < 0) {
            return false;
        }
        int step = move == Move.EARLIER ? -1 : 1;
        for (int candidate = position + step; candidate >= 0 && candidate < executionOrder.size(); candidate += step) {
            if (planRows.get(executionOrder.get(candidate)).waiting()) {
                return true;
            }
        }
        return false;
    }

    boolean canReorder() {
        return executionOrder.size() >= 2 && waitingCount >= 2;
    }

    void showExecutionOrder(List<Integer> order) {
        if (executionOrder.equals(order)) {
            return;
        }
        executionOrder = List.copyOf(order);
        planRows.forEach(row -> row.executionRank.set(null));
        for (int position = 0; position < order.size(); position++) {
            planRows.get(order.get(position)).executionRank.set(position + 1);
        }
        executionRank.setVisible(!order.isEmpty());
        if (order.isEmpty()) {
            table.getSortOrder().remove(executionRank);
        } else if (table.getSortOrder().isEmpty()) {
            executionRank.setSortType(TableColumn.SortType.ASCENDING);
            table.getSortOrder().add(executionRank);
        } else if (table.getSortOrder().contains(executionRank)) {
            table.sort();
        }
    }

    void filter(Optional<Outcome> outcome) {
        if (activeFilter.equals(outcome)) {
            return;
        }
        activeFilter = outcome;
        var selected = Set.copyOf(selectedRows());
        table.getSelectionModel().clearSelection();
        filteredRows.setPredicate(row -> outcome.isEmpty() || outcome.get() == row.outcome.get());
        table.setPlaceholder(new Label(messages.text(outcome.isPresent() ? "batch.filter.empty" : "batch.empty")));
        if (!selected.isEmpty()) {
            selectVisibleRows(selected::contains);
        }
    }

    private List<Row> selectedRows() {
        return table.getSelectionModel().getSelectedItems().stream().filter(Objects::nonNull).toList();
    }

    private void selectVisibleRows(Predicate<Row> keepSelected) {
        var visible = table.getItems();
        int[] selected = IntStream.range(0, visible.size()).filter(index -> keepSelected.test(visible.get(index)))
                .toArray();
        if (selected.length > 0) {
            table.getSelectionModel().selectIndices(selected[0], Arrays.copyOfRange(selected, 1, selected.length));
        }
    }

    void clear() {
        filter(Optional.empty());
        show(new BatchPlan(List.of()), List.of(), List.of(), Optional.empty(), false, Optional.empty(), Set.of(), Set.of());
    }

    void show(BatchPlan plan, BatchRecipe defaultRecipe, ContentDiscovery discovery, Set<Path> verified, Set<Path> excluded) {
        filter(Optional.empty());
        show(plan, List.of(), List.of(), Optional.of(defaultRecipe), false, Optional.of(discovery), verified, excluded);
    }

    private void show(BatchPlan plan, List<Update> updates, List<UUID> ids, Optional<BatchRecipe> defaultRecipe,
                      boolean saved, Optional<ContentDiscovery> discovery, Set<Path> verified, Set<Path> excluded) {
        showExecutionOrder(List.of());
        analysisStatus.setVisible(false);
        verifiedOutput.setVisible(!verified.isEmpty());
        var contentSearch = discovery.filter(ContentDiscovery::enabled);
        status.setText(messages.text(saved || contentSearch.isPresent() ? "batch.status" : "batch.destinationStatus"));
        var selected = selectedRows();
        Set<UUID> selectedIds = selected.stream().flatMap(row -> row.id.stream())
                .collect(Collectors.toUnmodifiableSet());
        boolean sameDraftOrder = !selected.isEmpty() && !saved && plan.entries().size() == planRows.size()
                && IntStream.range(0, planRows.size()).allMatch(index ->
                        planRows.get(index).entry.source().equals(plan.entries().get(index).source()));
        Set<Integer> selectedPositions = sameDraftOrder ? selected.stream().map(row -> row.index)
                .collect(Collectors.toUnmodifiableSet()) : Set.of();
        Set<Path> selectedSources = ids.isEmpty() && !sameDraftOrder ? selected.stream().map(row -> row.entry.source())
                .collect(Collectors.toUnmodifiableSet()) : Set.of();
        table.getSelectionModel().clearSelection();
        var newRows = new ArrayList<Row>(plan.entries().size());
        for (int index = 0; index < plan.entries().size(); index++) {
            var id = ids.isEmpty() ? Optional.<UUID>empty() : Optional.of(ids.get(index));
            var entry = plan.entries().get(index);
            boolean excludedHere = excluded.contains(entry.source())
                    && entry.problem().filter(problem -> problem == BatchPlan.Problem.DUPLICATE_SOURCE).isEmpty();
            newRows.add(plannedRow(entry, index, id, defaultRecipe, saved, contentSearch,
                    verified.contains(entry.source()), excludedHere));
        }
        updates.forEach(update -> update(newRows.get(update.index()), update));
        waitingCount = newRows.stream().filter(Row::waiting).count();
        planRows.setAll(newRows);
        if (!selectedIds.isEmpty() || !selectedSources.isEmpty() || !selectedPositions.isEmpty()) {
            selectVisibleRows(row -> row.id.filter(selectedIds::contains).isPresent()
                    || selectedSources.contains(row.entry.source()) || selectedPositions.contains(row.index));
        }
        if (selectedIds.isEmpty() && !updates.isEmpty() && !hasSelection() && !table.getItems().isEmpty()) {
            table.getSelectionModel().selectFirst();
        }
    }

    boolean update(Update update) {
        var row = planRows.get(update.index());
        boolean stateChanged = row.state != update.state();
        boolean wasWaiting = row.waiting();
        update(row, update);
        if (row.waiting() != wasWaiting) {
            waitingCount += wasWaiting ? -1 : 1;
        }
        return stateChanged;
    }

    private void update(Row row, Update update) {
        row.state = update.state();
        row.passage = update.outputStatus().filter(status -> status == PublishedOutputStatus.MATCHES)
                .flatMap(ignored -> update.result()).filter(Av1ConversionResult::published)
                .flatMap(Av1ConversionResult::passage);
        row.status.set(messages.batchStatus(update));
        row.describe(messages.batchUpdate(update));
        row.outcome.set(BatchReport.outcome(update));
    }

    void showSaved(BatchPlan plan, List<Update> updates, List<UUID> ids, BatchRecipe defaultRecipe) {
        show(plan, updates, ids, Optional.of(defaultRecipe), true, Optional.empty(), Set.of(), Set.of());
    }

    boolean hasEstimates() {
        return analysisStatus.isVisible();
    }

    void showEstimates(List<Estimate> estimates) {
        for (Row row : planRows) {
            row.analysisStatus.set(messages.text("analysis.status.SKIPPED"));
        }
        for (Estimate estimate : estimates) {
            var row = planRows.get(estimate.index());
            row.analysisStatus.set(messages.analysisCell(estimate));
            String analysis = messages.analysisDetails(estimate);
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

    private Row plannedRow(BatchPlan.Entry entry, int index, Optional<UUID> id, Optional<BatchRecipe> defaultRecipe,
                           boolean saved, Optional<ContentDiscovery> contentSearch, boolean verified, boolean excluded) {
        var row = new Row(entry, index, id, entry.recipeOverride().or(() -> defaultRecipe), verified, excluded);
        boolean excludedAtApproval = entry.problem().filter(problem -> problem == BatchPlan.Problem.VERIFIED_OUTPUT_EXCLUDED)
                .isPresent();
        var ordinaryProblem = entry.problem().filter(problem -> problem != BatchPlan.Problem.VERIFIED_OUTPUT_EXCLUDED);
        if (saved && entry.ready()) {
            row.status.set(messages.text("batch.state.NOT_RUN"));
            row.describe("");
        } else if (saved && excludedAtApproval) {
            row.status.set(messages.text("batch.verified.excluded"));
            row.describe(messages.batchProblem(BatchPlan.Problem.VERIFIED_OUTPUT_EXCLUDED));
        } else if (saved) {
            row.status.set(messages.text("batch.blockedAtPreview"));
            row.describe(messages.format("batch.detail.blocked", messages.batchProblem(entry.problem().orElseThrow())));
        } else if (ordinaryProblem.isEmpty() && contentSearch.isPresent()) {
            boolean recognized = contentSearch.orElseThrow().recognized().contains(entry.source());
            row.status.set(messages.text(recognized ? "batch.import.recognized" : "batch.import.notExamined"));
            row.describe(messages.text(recognized ? "batch.import.recognizedHelp" : "batch.import.notExaminedHelp"));
        } else {
            row.status.set(ordinaryProblem.map(this::plannedStatus)
                    .orElseGet(() -> messages.text("batch.destinationReady")));
            row.describe(ordinaryProblem.map(messages::batchProblem).orElse(""));
        }
        return row;
    }

    private String plannedStatus(BatchPlan.Problem problem) {
        return switch (problem) {
            case DESTINATION_EXISTS, DUPLICATE_DESTINATION, DESTINATION_OVERLAP -> messages.text("batch.state.CONFLICT");
            case DUPLICATE_SOURCE -> messages.text("batch.duplicate");
            case SOURCE_PROFILE_UNQUALIFIED -> messages.text("batch.import.profileUnqualified");
            case SOURCE_CONTENT_UNREADABLE -> messages.text("batch.import.contentUnreadable");
            case SOURCE_CONTENT_UNCONFIRMED -> messages.text("batch.import.contentUnconfirmed");
            case SOURCE_NO_VIDEO -> messages.text("batch.import.noVideo");
            default -> messages.text("batch.blocked");
        };
    }

    private final class Row {
        private final BatchPlan.Entry entry;
        private final int index;
        private final Optional<UUID> id;
        private final Optional<BatchRecipe> recipe;
        private final boolean verified;
        private final boolean excluded;
        private final ReadOnlyStringWrapper status = new ReadOnlyStringWrapper();
        private final ReadOnlyStringWrapper analysisStatus = new ReadOnlyStringWrapper();
        private final ReadOnlyStringWrapper description = new ReadOnlyStringWrapper("");
        private final ReadOnlyObjectWrapper<Integer> executionRank = new ReadOnlyObjectWrapper<>();
        private final ReadOnlyObjectWrapper<Outcome> outcome;
        private State state = State.NOT_RUN;
        private Optional<PassageReport> passage = Optional.empty();

        private Row(BatchPlan.Entry entry, int index, Optional<UUID> id, Optional<BatchRecipe> recipe,
                    boolean verified, boolean excluded) {
            this.entry = entry;
            this.index = index;
            this.id = id;
            this.recipe = recipe;
            this.verified = verified;
            this.excluded = excluded;
            outcome = new ReadOnlyObjectWrapper<>(entry.ready() ? Outcome.INCOMPLETE : Outcome.BLOCKED);
        }

        private String source() {
            return entry.source().toString();
        }

        private String destination() {
            return entry.destination().map(Path::toString).orElse("");
        }

        private String verifiedOutputLabel() {
            return verified ? messages.text(excluded ? "batch.verified.excluded" : "batch.verified.match") : "";
        }

        private boolean waiting() {
            return entry.ready() && (state == State.NOT_RUN || state == State.INTERRUPTED);
        }

        private void describe(String description) {
            this.description.set(description);
        }

        private String formatDetails(String description) {
            String paths = messages.format("batch.detail.source", source());
            if (entry.destination().isPresent()) {
                paths += "\n" + messages.format("batch.detail.destination", destination());
            }
            if (recipe.isPresent()) {
                paths += "\n" + messages.rowRecipe(recipe.orElseThrow());
            }
            var details = new ArrayList<String>();
            if (!description.isEmpty()) {
                details.add(description);
            }
            if (verified) {
                details.add(messages.text("batch.verified.matchDetail"));
            }
            if (excluded) {
                details.add(messages.batchProblem(BatchPlan.Problem.VERIFIED_OUTPUT_EXCLUDED));
            }
            details.add(paths);
            return String.join("\n\n", details);
        }
    }

    private TableColumn<Row, String> column(String title, double width, Function<Row, ObservableValue<String>> value) {
        return column(title, width, value, false);
    }

    private TableColumn<Row, String> column(String title, double width, Function<Row, ObservableValue<String>> value,
                                            boolean wrap) {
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
            cell.setWrapText(wrap);
            cell.setTextOverrun(wrap ? OverrunStyle.CLIP : OverrunStyle.LEADING_ELLIPSIS);
            return cell;
        });
        return column;
    }
}
