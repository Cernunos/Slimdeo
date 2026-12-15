// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.List;
import javafx.geometry.HPos;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import cernunos.slimdeo.application.batch.BatchOutcome.Summary;

/** A single absolute storage scale for the whole lot and every profile. */
final class BatchStorageChart extends VBox {
    private static final String NEW_FILES_STYLE = "batch-storage-new";
    private static final String SAVED_STYLE = "batch-storage-saved";
    private static final String RETAINED_STYLE = "batch-storage-retained";

    BatchStorageChart(List<BatchStatisticsRow> rows, Messages messages, BatchSavingsMessages text) {
        super(9);
        setId("batch-storage-chart");
        var overall = rows.getFirst().summary();
        var title = label(messages.text("batch.statistics.chartTitle"), "batch-statistics-section");
        getChildren().add(title);
        if (overall.savings().sourceBytes().add(overall.retainedSourceBytes()).signum() == 0) {
            getChildren().add(label(messages.text("batch.results.savingsUnavailable"), "batch-statistics-caption"));
            return;
        }
        var scale = StorageScale.covering(overall.savings().sourceBytes().add(overall.retainedSourceBytes()));
        var chart = grid();
        chart.add(label(messages.text("batch.statistics.saved"), "batch-statistics-heading"), 2, 0);
        chart.add(label(messages.text("batch.statistics.gain"), "batch-statistics-heading"), 3, 0);
        for (int index = 0; index < rows.size(); index++) {
            addRow(chart, rows.get(index), index + 1, scale, text);
        }
        chart.add(new Axis(scale.ticks().stream().map(tick -> text.axisSize(tick, scale.maximum())).toList()),
                1, rows.size() + 1);
        var legend = new FlowPane(16, 5,
                legend(messages.text("batch.statistics.newFiles"), NEW_FILES_STYLE),
                legend(messages.text("batch.statistics.saved"), SAVED_STYLE),
                legend(messages.text("batch.statistics.retained"), RETAINED_STYLE));
        legend.setAlignment(Pos.CENTER);
        getChildren().addAll(label(messages.text("batch.statistics.chartScale"), "batch-statistics-caption"), chart, legend);
    }

    private static GridPane grid() {
        var grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(8);
        var profile = new ColumnConstraints(110, 150, 195);
        var bars = new ColumnConstraints(130, 420, Double.MAX_VALUE);
        bars.setHgrow(Priority.ALWAYS);
        var saved = new ColumnConstraints(90, 125, 160);
        var percent = new ColumnConstraints(80, 90, 110);
        saved.setHalignment(HPos.RIGHT);
        percent.setHalignment(HPos.RIGHT);
        grid.getColumnConstraints().addAll(profile, bars, saved, percent);
        return grid;
    }

    private static void addRow(GridPane grid, BatchStatisticsRow row, int index, StorageScale scale,
                               BatchSavingsMessages text) {
        Summary summary = row.summary();
        grid.add(label(row.name(), index == 1 ? "detail-title" : "batch-statistics-caption"), 0, index);
        var bar = new StackedBar(scale, summary);
        bar.setAccessibleText(String.join(" · ", row.name(),
                text.barDescription(summary)));
        javafx.scene.control.Tooltip.install(bar, new javafx.scene.control.Tooltip(text.barDescription(summary)));
        grid.add(bar, 1, index);
        grid.add(label(text.amount(summary.savings()), "batch-statistics-chart-amount"), 2, index);
        grid.add(label(text.gainRate(summary.savings()), "batch-statistics-chart-amount"), 3, index);
    }

    private static HBox legend(String title, String style) {
        var swatch = new Region();
        swatch.getStyleClass().addAll("batch-storage-swatch", style);
        var item = new HBox(6, swatch, new Label(title));
        item.setAlignment(Pos.CENTER_LEFT);
        return item;
    }

    static Label label(String value, String style) {
        var label = new Label(value);
        label.setWrapText(true);
        label.setMinWidth(0);
        label.setMinHeight(Region.USE_PREF_SIZE);
        label.getStyleClass().add(style);
        return label;
    }

    /** Segments are laid out directly in the common coordinate system, including subpixel widths. */
    static final class StackedBar extends Region {
        private final Region newFiles = new Region();
        private final Region saved = new Region();
        private final Region retained = new Region();
        private final double newFraction;
        private final double savedFraction;
        private final double retainedFraction;

        StackedBar(StorageScale scale, Summary summary) {
            newFraction = scale.fraction(summary.savings().mkvBytes());
            savedFraction = scale.fraction(summary.savings().savedBytes());
            newFiles.getStyleClass().add(NEW_FILES_STYLE);
            saved.getStyleClass().add(SAVED_STYLE);
            retainedFraction = scale.fraction(summary.retainedSourceBytes());
            retained.getStyleClass().add(RETAINED_STYLE);
            getChildren().addAll(newFiles, saved, retained);
            getStyleClass().add("batch-storage-bar");
            setAccessibleRole(AccessibleRole.TEXT);
            setMinHeight(26);
            setPrefHeight(29);
            setMaxHeight(29);
        }

        @Override
        protected void layoutChildren() {
            double newWidth = getWidth() * newFraction;
            newFiles.resizeRelocate(0, 0, newWidth, getHeight());
            double savedWidth = getWidth() * savedFraction;
            saved.resizeRelocate(newWidth, 0, savedWidth, getHeight());
            retained.resizeRelocate(newWidth + savedWidth, 0, getWidth() * retainedFraction, getHeight());
        }
    }

    private static final class Axis extends Pane {
        private final List<Label> ticks;

        private Axis(List<String> labels) {
            ticks = labels.stream().map(value -> label(value, "batch-statistics-caption")).toList();
            ticks.forEach(tick -> tick.setWrapText(false));
            getChildren().addAll(ticks);
            setMinHeight(22);
            setPrefHeight(25);
        }

        @Override
        protected void layoutChildren() {
            for (int i = 0; i < ticks.size(); i++) {
                var tick = ticks.get(i);
                boolean show = i == 0 || i == ticks.size() - 1 || getWidth() >= 360 || (getWidth() >= 180 && i % 2 == 0);
                tick.setVisible(show);
                double width = tick.prefWidth(-1);
                double center = getWidth() * i / (ticks.size() - 1);
                tick.resizeRelocate(Math.max(0, Math.min(getWidth() - width, center - width / 2)), 0,
                        width, tick.prefHeight(width));
            }
        }
    }
}
