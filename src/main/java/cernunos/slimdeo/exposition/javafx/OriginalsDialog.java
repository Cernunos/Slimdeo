// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.Callable;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Modality;
import javafx.stage.Window;
import cernunos.slimdeo.application.batch.OriginalFileActions;
import cernunos.slimdeo.application.batch.OriginalFileActions.Outcome;
import cernunos.slimdeo.application.batch.OriginalFileActions.Result;
import cernunos.slimdeo.application.batch.BatchStoreException;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;

/** Explicit actions for originals of a completed batch with verified publications. */
final class OriginalsDialog {
    private enum Operation {
        ARCHIVE("batch.originals.", Outcome.MOVED), TRASH("batch.originals.trash.", Outcome.TRASHED);

        private final String prefix;
        private final Outcome success;

        Operation(String prefix, Outcome success) {
            this.prefix = prefix;
            this.success = success;
        }

        String key(String suffix) {
            return prefix + suffix;
        }
    }

    private final Messages messages;
    private final OriginalFileActions originals;

    OriginalsDialog(Messages messages, OriginalFileActions originals) {
        this.messages = messages;
        this.originals = originals;
    }

    static boolean available(Snapshot snapshot) {
        return !snapshot.resumable() && snapshot.savings().overall().available() > 0
                && snapshot.updates().stream().allMatch(BatchRun::isComplete);
    }

    void showArchive(Window owner, UUID batchId) {
        var picker = new DirectoryChooser();
        picker.setTitle(messages.text("batch.originals.choose"));
        var chosen = picker.showDialog(owner);
        if (chosen == null) {
            return;
        }
        Path destination = chosen.toPath();
        var dialogs = new BatchDialogs(owner, messages);
        if (dialogs.confirmOriginalArchive(destination)) {
            run(owner, dialogs, Operation.ARCHIVE, () -> originals.archive(batchId, destination));
        }
    }

    void showTrash(Window owner, UUID batchId) {
        var dialogs = new BatchDialogs(owner, messages);
        if (dialogs.confirmOriginalTrash()) {
            run(owner, dialogs, Operation.TRASH, () -> originals.trash(batchId));
        }
    }

    private void run(Window owner, BatchDialogs dialogs, Operation operation, Callable<Result> action) {
        var dialog = new Dialog<Void>();
        dialog.initOwner(owner);
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.setTitle(messages.text(operation.key("action")));
        var pane = dialog.getDialogPane();
        pane.setId("batch-originals-progress");
        pane.setPrefWidth(400);

        var status = new Label(messages.text(operation.key("progress")));
        status.setWrapText(true);
        var progress = new ProgressBar(ProgressBar.INDETERMINATE_PROGRESS);
        progress.setMaxWidth(Double.MAX_VALUE);
        progress.setAccessibleText(status.getText());
        status.setLabelFor(progress);
        pane.setContent(new VBox(12, status, progress));

        var stopType = new ButtonType(messages.text("batch.cancel"), ButtonBar.ButtonData.CANCEL_CLOSE);
        pane.getButtonTypes().setAll(stopType);
        var stop = (Button) pane.lookupButton(stopType);
        var task = new Task<Result>() {
            @Override
            protected Result call() throws Exception {
                return action.call();
            }
        };
        var worker = Thread.ofPlatform().name("slimdeo-original-files").unstarted(task);
        Runnable requestStop = () -> {
            if (!stop.isDisabled()) {
                stop.setDisable(true);
                status.setText(messages.text(operation.key("stopping")));
                worker.interrupt();
            }
        };
        stop.addEventFilter(ActionEvent.ACTION, event -> {
            event.consume();
            requestStop.run();
        });
        dialog.setOnCloseRequest(event -> {
            event.consume();
            requestStop.run();
        });
        task.setOnSucceeded(event -> showResult(dialog, dialogs, operation, describe(task.getValue(), messages, operation)));
        task.setOnFailed(event -> showResult(dialog, dialogs, operation, error(task.getException(), operation)));
        dialog.setOnShown(event -> {
            stop.requestFocus();
            worker.start();
        });
        dialog.show();
    }

    private String error(Throwable failure, Operation operation) {
        return failure instanceof BatchStoreException ? messages.batchActionError(failure)
                : messages.text(operation.key("error"));
    }

    private static void showResult(Dialog<Void> progress, BatchDialogs dialogs, Operation operation, String result) {
        progress.setOnCloseRequest(null);
        progress.close();
        dialogs.showReport(operation.key("action"), result);
    }

    static String describe(Result result, Messages messages) {
        return describe(result, messages, Operation.ARCHIVE);
    }

    private static String describe(Result result, Messages messages, Operation operation) {
        var report = new StringJoiner("\n");
        long completed = result.items().stream().filter(item -> item.outcome() == operation.success).count();
        report.add(messages.format(operation.key("summary"), completed, result.items().size() - completed));
        result.folder().ifPresent(path -> report.add(messages.format("batch.originals.location", path)));
        if (result.interrupted()) {
            report.add(messages.text(operation.key("interrupted")));
        }
        for (var item : result.items()) {
            report.add("").add(item.source().toString());
            report.add(messages.text("batch.originals." + item.outcome().name()));
            item.detail().ifPresent(path -> report.add(path.toString()));
        }
        return report.toString();
    }
}
