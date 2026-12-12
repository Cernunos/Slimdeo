// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.value.ObservableValue;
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

/** Présente le plan affiché et les résultats des mêmes lignes pendant son exécution. */
final class BatchTable {
    private final Messages messages;
    private final TableView<Row> table = new TableView<>();
    private final TextArea details = new TextArea();
    private final TableColumn<Row, String> status;
    private final TableColumn<Row, String> analysisStatus;

    BatchTable(Messages messages) {
        this.messages = messages;
        table.setId("batch-table");
        table.setAccessibleText(messages.text("batch.table"));
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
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
        return table.getSelectionModel().getSelectedItems().stream().map(row -> row.entry.source()).toList();
    }

    boolean hasSelection() {
        return !table.getSelectionModel().isEmpty();
    }

    Optional<SelectedPassage> selectedPassage() {
        var selection = table.getSelectionModel();
        return Optional.ofNullable(selection.getSelectedItem()).flatMap(row -> row.passage)
                .map(report -> new SelectedPassage(selection.getSelectedIndex(), report));
    }

    record SelectedPassage(int rowIndex, PassageReport report) {
    }

    void show(BatchPlan plan) {
        analysisStatus.setVisible(false);
        status.setText(messages.text("batch.destinationStatus"));
        Set<Path> selection = Set.copyOf(selectedSources());
        table.getSelectionModel().clearSelection();
        table.getItems().setAll(plan.entries().stream().map(this::plannedRow).toList());
        for (int index = 0; index < table.getItems().size(); index++) {
            if (selection.contains(table.getItems().get(index).entry.source())) {
                table.getSelectionModel().select(index);
            }
        }
    }

    void update(Update update) {
        var row = table.getItems().get(update.index());
        row.passage = update.outputStatus().filter(status -> status == PublishedOutputStatus.MATCHES)
                .flatMap(ignored -> update.result()).filter(Av1ConversionResult::published)
                .flatMap(Av1ConversionResult::passage);
        row.status.set(messages.batchStatus(update));
        row.describe(messages.batchUpdate(update));
    }

    void showSaved(BatchPlan plan, List<Update> updates) {
        show(plan);
        status.setText(messages.text("batch.status"));
        for (Row row : table.getItems()) {
            if (row.entry.ready()) {
                row.status.set(messages.text("batch.state.NOT_RUN"));
            } else {
                var problem = row.entry.problem().orElseThrow();
                row.status.set(messages.text("batch.blockedAtPreview"));
                row.describe(messages.format("batch.detail.blocked", messages.batchProblem(problem)));
            }
        }
        updates.forEach(this::update);
        if (!updates.isEmpty() && !hasSelection() && !table.getItems().isEmpty()) {
            table.getSelectionModel().selectFirst();
        }
    }

    boolean hasEstimates() {
        return analysisStatus.isVisible();
    }

    void showEstimates(List<Estimate> estimates, int target) {
        for (Row row : table.getItems()) {
            row.analysisStatus.set(messages.text("analysis.status.SKIPPED"));
        }
        for (Estimate estimate : estimates) {
            var row = table.getItems().get(estimate.index());
            row.analysisStatus.set(messages.analysisStatus(estimate));
            String analysis = messages.analysisDetails(estimate, target);
            String conflict = row.entry.problem().map(messages::batchProblem).orElse("");
            row.describe(conflict.isEmpty() ? analysis : conflict + "\n\n" + analysis);
        }
        analysisStatus.setVisible(!estimates.isEmpty());
        if (!estimates.isEmpty() && !hasSelection()) {
            int index = estimates.stream().filter(estimate -> estimate.analysis().isPresent())
                    .findFirst().orElse(estimates.getFirst()).index();
            table.getSelectionModel().select(index);
            table.scrollTo(index);
        }
        details.setScrollTop(0);
        details.setScrollLeft(0);
    }

    private Row plannedRow(BatchPlan.Entry entry) {
        var row = new Row(entry);
        row.status.set(entry.problem().map(this::plannedStatus)
                .orElseGet(() -> messages.text("batch.destinationReady")));
        row.describe(entry.problem().map(messages::batchProblem).orElse(""));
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
        private final ReadOnlyStringWrapper status = new ReadOnlyStringWrapper();
        private final ReadOnlyStringWrapper analysisStatus = new ReadOnlyStringWrapper();
        private final ReadOnlyStringWrapper details = new ReadOnlyStringWrapper();
        private Optional<PassageReport> passage = Optional.empty();

        private Row(BatchPlan.Entry entry) {
            this.entry = entry;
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
        // The indices emitted by the runner refer to the displayed plan order.
        column.setSortable(false);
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
