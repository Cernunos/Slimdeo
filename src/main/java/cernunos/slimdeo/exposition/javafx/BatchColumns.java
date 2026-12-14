// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.function.Function;
import javafx.beans.value.ObservableValue;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.Tooltip;

/** Formats plan and result columns without replacing their sortable values with display text. */
final class BatchColumns {
    private BatchColumns() {
    }

    static <R, V> TableColumn<R, V> column(String title, double width, Function<R, ObservableValue<V>> value,
                                           Function<V, String> display, boolean wrap) {
        var column = new TableColumn<R, V>(title);
        column.setPrefWidth(width);
        column.setMinWidth(100);
        column.setReorderable(false);
        column.setCellValueFactory(cell -> value.apply(cell.getValue()));
        column.setCellFactory(ignored -> {
            var cell = new TableCell<R, V>() {
                private final Tooltip tooltip = new Tooltip();

                @Override
                protected void updateItem(V item, boolean empty) {
                    super.updateItem(item, empty);
                    String text = empty ? null : display.apply(item);
                    setText(text);
                    if (text == null || text.isEmpty()) {
                        setTooltip(null);
                    } else {
                        tooltip.setText(text);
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
