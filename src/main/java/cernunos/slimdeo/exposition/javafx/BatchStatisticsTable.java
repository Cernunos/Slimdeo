// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.List;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;

/** Numeric and keyboard-accessible counterpart of the absolute storage chart. */
final class BatchStatisticsTable extends TableView<BatchStatisticsRow> {
    BatchStatisticsTable(List<BatchStatisticsRow> rows, Messages messages, BatchSavingsMessages storage,
                         BatchQualityMessages quality) {
        setId("batch-statistics-table");
        getStyleClass().add("batch-statistics-table");
        setAccessibleText(messages.text("batch.statistics.details"));
        setItems(FXCollections.observableArrayList(rows));
        setEditable(false);
        setFixedCellSize(30);
        setPrefHeight(62 + 30.0 * Math.min(rows.size(), 8));
        setMinHeight(116);
        storageColumns(messages, storage);
        qualityColumns(messages, quality);
        coverageColumns(messages, storage, quality);
        setRowFactory(table -> new TableRow<>() {
            @Override
            protected void updateItem(BatchStatisticsRow item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove("batch-statistics-total-row");
                if (!empty && item == rows.getFirst()) {
                    getStyleClass().add("batch-statistics-total-row");
                }
            }
        });
    }

    private void storageColumns(Messages messages, BatchSavingsMessages text) {
        add(messages, "batch.statistics.profile", 140, BatchStatisticsRow::name);
        add(messages, "batch.statistics.verified", 83, row -> messages.format("batch.statistics.ratio", row.summary().savings().available(), row.summary().savings().total()));
        add(messages, "batch.statistics.original", 100, row -> text.originalSize(row.summary().savings()));
        add(messages, "batch.statistics.newFilesColumn", 105, row -> text.outputSize(row.summary().savings()));
        add(messages, "batch.statistics.savedColumn", 105, row -> text.amount(row.summary().savings()));
        add(messages, "batch.statistics.gain", 70, row -> text.gainRate(row.summary().savings()));
    }

    private void qualityColumns(Messages messages, BatchQualityMessages text) {
        add(messages, "batch.statistics.recordedVmaf", 122, row -> text.recordedRange(row.summary().quality()));
        add(messages, "batch.statistics.measurement", 111,
                row -> text.ratio(row.summary().quality().vmafMeasured(), row.summary().quality().published()));
        add(messages, "batch.statistics.qualityMet", 125, row -> text.compliance(row.summary().quality()));
        add(messages, "batch.statistics.targets", 92, row -> text.targetList(row.summary().quality()));
    }

    private void coverageColumns(Messages messages, BatchSavingsMessages storage, BatchQualityMessages quality) {
        add(messages, "batch.statistics.retained", 120, row -> storage.retainedSize(row.summary()));
        add(messages, "batch.statistics.sizeMeasured", 100, row -> quality.ratio(row.summary().savings().measured(), row.summary().savings().available()));
        add(messages, "batch.statistics.retainedSize", 175, row -> storage.retainedCoverage(row.summary()));
        add(messages, "batch.statistics.proofColumn", 120,
                row -> quality.ratio(row.summary().quality().proofComplete(), row.summary().quality().published()));
    }

    private void add(Messages messages, String key, double width, Function<BatchStatisticsRow, String> value) {
        var column = new TableColumn<BatchStatisticsRow, String>(messages.text(key));
        var heading = new Text(messages.text(key));
        heading.setFont(Font.font(Font.getDefault().getFamily(), FontWeight.BOLD, Font.getDefault().getSize()));
        double headerWidth = heading.getLayoutBounds().getWidth() + 24;
        column.setPrefWidth(Math.max(width, headerWidth));
        column.setMinWidth(Math.max(width * .7, headerWidth));
        column.setSortable(false); // Overall first, then descending absolute savings as projected.
        column.setReorderable(false);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setCellFactory(ignored -> new javafx.scene.control.TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
                setTooltip(empty || item == null ? null : new javafx.scene.control.Tooltip(item));
            }
        });
        getColumns().add(column);
    }
}
