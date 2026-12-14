// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.util.StringJoiner;
import java.util.UUID;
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
import cernunos.slimdeo.application.batch.ArchiveOriginals;
import cernunos.slimdeo.application.batch.ArchiveOriginals.Outcome;
import cernunos.slimdeo.application.batch.ArchiveOriginals.Result;
import cernunos.slimdeo.application.batch.BatchStoreException;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;

/** Separate, explicit archive action for a completed batch with verified publications. */
final class ArchiveOriginalsDialog {
    private static final String TITLE = "batch.originals.action";
    private final Messages messages;
    private final ArchiveOriginals originals;

    ArchiveOriginalsDialog(Messages messages, ArchiveOriginals originals) {
        this.messages = messages;
        this.originals = originals;
    }

    static boolean available(Snapshot snapshot) {
        return !snapshot.resumable() && snapshot.savings().overall().available() > 0
                && snapshot.updates().stream().allMatch(BatchRun::isComplete);
    }

    void show(Window owner, UUID batchId) {
        var picker = new DirectoryChooser();
        picker.setTitle(messages.text("batch.originals.choose"));
        var chosen = picker.showDialog(owner);
        if (chosen == null) {
            return;
        }
        Path destination = chosen.toPath();
        var dialogs = new BatchDialogs(owner, messages);
        if (dialogs.confirmOriginalArchive(destination)) {
            transfer(owner, dialogs, batchId, destination);
        }
    }

    private void transfer(Window owner, BatchDialogs dialogs, UUID batchId, Path destination) {
        var dialog = new Dialog<Void>();
        dialog.initOwner(owner);
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.setTitle(messages.text(TITLE));
        var pane = dialog.getDialogPane();
        pane.setId("batch-originals-progress");
        pane.setPrefWidth(400);

        var status = new Label(messages.text("batch.originals.progress"));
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
                return originals.archive(batchId, destination);
            }
        };
        var worker = Thread.ofPlatform().name("slimdeo-original-archive").unstarted(task);
        Runnable requestStop = () -> {
            if (!stop.isDisabled()) {
                stop.setDisable(true);
                status.setText(messages.text("batch.originals.stopping"));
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
        task.setOnSucceeded(event -> showResult(dialog, dialogs, describe(task.getValue(), messages)));
        task.setOnFailed(event -> showResult(dialog, dialogs, error(task.getException())));
        dialog.setOnShown(event -> {
            stop.requestFocus();
            worker.start();
        });
        dialog.show();
    }

    private String error(Throwable failure) {
        return failure instanceof BatchStoreException ? messages.batchActionError(failure)
                : messages.text("batch.originals.error");
    }

    private static void showResult(Dialog<Void> progress, BatchDialogs dialogs, String result) {
        progress.setOnCloseRequest(null);
        progress.close();
        dialogs.showReport(TITLE, result);
    }

    static String describe(Result result, Messages messages) {
        var report = new StringJoiner("\n");
        long moved = result.items().stream().filter(item -> item.outcome() == Outcome.MOVED).count();
        report.add(messages.format("batch.originals.summary", moved, result.items().size() - moved));
        result.folder().ifPresent(path -> report.add(messages.format("batch.originals.location", path)));
        if (result.interrupted()) {
            report.add(messages.text("batch.originals.interrupted"));
        }
        for (var item : result.items()) {
            report.add("").add(item.source().toString());
            report.add(messages.text("batch.originals." + item.outcome().name()));
            item.detail().ifPresent(path -> report.add(path.toString()));
        }
        return report.toString();
    }
}
