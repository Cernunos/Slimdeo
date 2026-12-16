// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.Optional;
import java.util.function.Supplier;
import java.util.function.Consumer;
import javafx.scene.Node;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.stage.Window;
import cernunos.slimdeo.application.batch.BatchWorkspaceReport;

final class BatchFeedback {
    private final Label status = new Label();
    private final Button diskSpace = new Button();

    HBox controls(Window owner, Messages messages, Supplier<Optional<BatchWorkspaceReport>> currentReport) {
        status.setId("batch-feedback");
        status.setWrapText(true);
        status.setMinWidth(0);
        status.setMinHeight(Region.USE_PREF_SIZE);
        status.setMaxWidth(Double.MAX_VALUE);
        status.visibleProperty().bind(status.textProperty().isNotEmpty());
        status.managedProperty().bind(status.visibleProperty());
        HBox.setHgrow(status, Priority.ALWAYS);

        diskSpace.setId("batch-disk-space");
        diskSpace.setText(messages.text("analysis.disk.open"));
        diskSpace.setAccessibleHelp(messages.text("analysis.disk.help"));
        diskSpace.setTooltip(new Tooltip(diskSpace.getAccessibleHelp()));
        diskSpace.setMinWidth(Region.USE_PREF_SIZE);
        diskSpace.setVisible(false);
        diskSpace.managedProperty().bind(diskSpace.visibleProperty());
        diskSpace.setOnAction(event -> currentReport.get().ifPresent(report -> {
            BatchWorkspaceDialog.show(owner, messages, report);
            diskSpace.requestFocus();
        }));

        var controls = new HBox(8, status, diskSpace);
        controls.setAlignment(Pos.CENTER_LEFT);
        controls.visibleProperty().bind(status.visibleProperty().or(diskSpace.visibleProperty()));
        controls.managedProperty().bind(controls.visibleProperty());
        return controls;
    }

    void setText(String text) {
        status.setText(text);
    }

    void showProgress(ProgressBar progress, BatchRun.Progress update) {
        setText(update.text());
        progress.setProgress(update.fraction().orElse(ProgressBar.INDETERMINATE_PROGRESS));
    }

    /** Restore the previous status only if another operation has not replaced it. */
    Consumer<String> temporaryStatus(String text, Node previousFocus, Consumer<String> showReport) {
        String previous = status.getText();
        setText(text);
        return report -> {
            if (text.equals(status.getText())) {
                setText(previous);
            }
            Optional.ofNullable(previousFocus).ifPresent(Node::requestFocus);
            showReport.accept(report);
        };
    }

    void showDiskSpace(boolean editable, Optional<BatchWorkspaceReport> workspaceReport) {
        diskSpace.setVisible(editable && workspaceReport.isPresent());
    }
}
