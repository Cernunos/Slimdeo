// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import cernunos.slimdeo.application.batch.BatchStoreException;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.files.BatchFiles.ScanIssue;

final class BatchDialogs {
    enum CloseDuringBatch { KEEP_OPEN, FINISH_CURRENT, INTERRUPT }

    private final Window owner;
    private final Messages messages;

    BatchDialogs(Window owner, Messages messages) {
        this.owner = owner;
        this.messages = messages;
    }

    Optional<Path> chooseLut() {
        var chooser = new FileChooser();
        chooser.setTitle(messages.text("batch.rendering.chooseTitle"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(
                messages.text("batch.rendering.cubeFiles"), "*.cube", "*.CUBE"));
        return Optional.ofNullable(chooser.showOpenDialog(owner)).map(File::toPath);
    }

    @FunctionalInterface
    interface ExportWriter {
        void write(Path destination) throws IOException, InterruptedException;
    }

    @FunctionalInterface
    interface ReportWriter {
        void write(Snapshot snapshot, Path destination) throws IOException, InterruptedException;
    }

    Optional<Callable<String>> chooseJournalExport(ExportWriter writer) {
        var format = new FileChooser.ExtensionFilter(messages.text("batch.journal.csv"), "*.csv");
        return chooseExport("batch.journal.exportTitle", "slimdeo-attempts.csv", format, writer,
                path -> messages.format("batch.journal.exported", path.getFileName()));
    }

    Optional<Callable<String>> chooseBatchReportExport(Snapshot displayed, UUID expectedId, ReportWriter writer) {
        if (displayed == null || !expectedId.equals(displayed.id())) {
            return Optional.empty();
        }
        var format = new FileChooser.ExtensionFilter(messages.text("batch.report.json"), "*.json");
        return chooseExport("batch.report.export", "slimdeo-rapport-lot.json", format, path -> writer.write(displayed, path),
                path -> messages.format("batch.report.exported", path.getFileName()));
    }

    String reportExportError(Throwable failure) {
        if (failure instanceof BatchStoreException error && error.reason() == BatchStoreException.Reason.WRITE_FAILED) {
            return messages.text("batch.report.writeFailed");
        }
        return messages.queueError(failure);
    }

    void showExportFailure(boolean report, Throwable failure, Consumer<String> status, Consumer<String> error) {
        if (report) {
            status.accept("");
            error.accept(reportExportError(failure));
        } else if (failure instanceof BatchStoreException journalFailure
                && journalFailure.reason() == BatchStoreException.Reason.NO_ATTEMPTS) {
            status.accept(messages.queueError(failure));
        } else {
            error.accept(messages.queueError(failure));
        }
    }

    private Optional<Callable<String>> chooseExport(String title, String fileName, FileChooser.ExtensionFilter format,
                                                    ExportWriter writer, Function<Path, String> success) {
        var chooser = new FileChooser();
        chooser.setTitle(messages.text(title));
        chooser.setInitialFileName(fileName);
        chooser.getExtensionFilters().add(format);
        return Optional.ofNullable(chooser.showSaveDialog(owner)).map(File::toPath).map(path -> () -> {
            writer.write(path);
            return success.apply(path);
        });
    }

    boolean confirmArchive() {
        return confirm("batch.archive.title", messages.text("batch.archive.body"), "batch.archive.action",
                "batch-archive-confirmation");
    }

    boolean confirmPurge() {
        return confirm("batch.journal.purgeTitle", messages.text("batch.journal.purgeBody"), "batch.journal.delete",
                "batch-purge-confirmation");
    }

    boolean confirmFullPurge() {
        return confirm("batch.data.purgeTitle", messages.text("batch.data.purgeBody"), "batch.data.delete",
                "batch-purge-all-confirmation");
    }

    boolean confirmDeleteHistory(String batchLabel) {
        return confirm("batch.history.deleteTitle", messages.format("batch.history.deleteBody", batchLabel),
                "batch.history.delete", "batch-history-delete-confirmation");
    }

    boolean confirmReplaceDraft() {
        return confirm("batch.retry.replaceTitle", messages.text("batch.retry.replaceBody"),
                "batch.retry.replaceAction", "batch-retry-draft-confirmation");
    }

    boolean confirmOpenCollection() {
        return confirm("batch.retry.replaceTitle", messages.text("batch.collections.replaceBody"),
                "batch.retry.replaceAction", "batch-collections-replace-confirmation");
    }

    boolean confirmRemoveCollection(String name) {
        return confirm("batch.collections.removeTitle", messages.format("batch.collections.removeBody", name),
                "batch.collections.remove", "batch-collections-remove-confirmation");
    }

    CloseDuringBatch closeDuringBatch() {
        var finish = new ButtonType(messages.text("batch.stopAfterCurrent"), ButtonBar.ButtonData.OTHER);
        var interrupt = new ButtonType(messages.text("batch.cancel"), ButtonBar.ButtonData.OTHER);
        var keep = new ButtonType(messages.text("batch.close.keep"), ButtonBar.ButtonData.CANCEL_CLOSE);
        var dialog = new Alert(Alert.AlertType.CONFIRMATION, messages.text("batch.close.body"));
        dialog.getButtonTypes().setAll(finish, interrupt, keep);
        configure(dialog, "batch.close.title");
        dialog.getDialogPane().setId("batch-close-confirmation");
        var keepButton = (Button) dialog.getDialogPane().lookupButton(keep);
        keepButton.setDefaultButton(true);
        dialog.setOnShown(event -> keepButton.requestFocus());
        var answer = dialog.showAndWait().orElse(keep);
        if (answer.equals(finish)) {
            return CloseDuringBatch.FINISH_CURRENT;
        }
        return answer.equals(interrupt) ? CloseDuringBatch.INTERRUPT : CloseDuringBatch.KEEP_OPEN;
    }

    boolean confirmOriginalArchive(Path folder) {
        return confirm("batch.originals.action", messages.format("batch.originals.confirm", folder),
                "batch.originals.move", "batch-originals-confirm");
    }

    boolean confirmOriginalTrash() {
        return confirm("batch.originals.trash.action", messages.text("batch.originals.trash.confirm"),
                "batch.originals.trash.move", "batch-originals-trash-confirm");
    }

    private boolean confirm(String title, String body, String action, String id) {
        var confirm = new ButtonType(messages.text(action), ButtonBar.ButtonData.OK_DONE);
        var cancel = new ButtonType(messages.text("batch.keep"), ButtonBar.ButtonData.CANCEL_CLOSE);
        var dialog = new Alert(Alert.AlertType.CONFIRMATION, body, confirm, cancel);
        configure(dialog, title);
        dialog.getDialogPane().setId(id);
        ((Button) dialog.getDialogPane().lookupButton(confirm)).setDefaultButton(false);
        var keep = (Button) dialog.getDialogPane().lookupButton(cancel);
        keep.setDefaultButton(true);
        dialog.setOnShown(event -> keep.requestFocus());
        return dialog.showAndWait().filter(confirm::equals).isPresent();
    }

    void showReport(String title, String report) {
        if (!owner.isShowing()) {
            return;
        }
        var close = new ButtonType(messages.text("passage.close"), ButtonBar.ButtonData.CANCEL_CLOSE);
        var dialog = new Alert(Alert.AlertType.NONE, "", close);
        configure(dialog, title);
        var text = reportText(title, report);
        dialog.getDialogPane().setContent(text);
        dialog.setResizable(true);
        dialog.setOnShown(event -> text.requestFocus());
        dialog.show();
    }

    void showInspectionReport(String report) {
        if (!owner.isShowing()) {
            return;
        }
        String title = "dialog.inspectionTitle";
        var copyReport = new ButtonType(messages.text("dialog.copyInspectionReport"), ButtonBar.ButtonData.OTHER);
        var close = new ButtonType(messages.text("passage.close"), ButtonBar.ButtonData.CANCEL_CLOSE);
        var dialog = new Alert(Alert.AlertType.NONE, "", copyReport, close);
        dialog.initOwner(owner);
        dialog.setTitle(messages.text(title));
        dialog.setResizable(true);

        var text = reportText(title, report);
        var status = new Label();
        status.setId("inspection-copy-status");
        status.setWrapText(true);
        var pane = dialog.getDialogPane();
        pane.setId("video-inspection-dialog");
        pane.setContent(new VBox(8, text, status));
        VBox.setVgrow(text, Priority.ALWAYS);
        var copyButton = (Button) pane.lookupButton(copyReport);
        copyButton.setId("inspection-copy-report");
        copyButton.addEventFilter(ActionEvent.ACTION, event -> {
            event.consume();
            var clipboard = new ClipboardContent();
            clipboard.putString(report);
            boolean copied = Clipboard.getSystemClipboard().setContent(clipboard);
            String feedback = messages.text(copied ? "dialog.inspectionReportCopied" : "dialog.inspectionReportCopyFailed");
            status.setText(feedback);
            copyButton.setAccessibleHelp(feedback);
        });
        dialog.setOnShown(event -> text.requestFocus());
        dialog.show();
    }

    private TextArea reportText(String title, String report) {
        var text = new TextArea(report);
        text.setId("desktop-report");
        text.setAccessibleHelp(messages.text(title));
        text.setEditable(false);
        text.setWrapText(true);
        text.setPrefColumnCount(54);
        text.setPrefRowCount(9);
        return text;
    }

    void showImportIssues(List<ScanIssue> issues) {
        var close = new ButtonType(messages.text("passage.close"), ButtonBar.ButtonData.CANCEL_CLOSE);
        var dialog = new Alert(Alert.AlertType.NONE, "", close);
        configure(dialog, "batch.import.detailsTitle");
        dialog.getDialogPane().setId("batch-import-issues-dialog");
        var list = new ListView<>(FXCollections.observableArrayList(issues));
        list.setAccessibleText(messages.text("batch.import.detailsTitle"));
        list.setPrefSize(640, 300);
        list.setCellFactory(view -> {
            var description = new Label();
            description.setWrapText(true);
            description.setMinWidth(0);
            var cell = new ListCell<ScanIssue>() {
                @Override
                protected void updateItem(ScanIssue issue, boolean empty) {
                    super.updateItem(issue, empty);
                    String text = empty || issue == null ? null : messages.importIssue(issue);
                    description.setText(text);
                    setAccessibleText(text);
                    setGraphic(text == null ? null : description);
                }
            };
            description.maxWidthProperty().bind(cell.widthProperty().subtract(20));
            return cell;
        });
        dialog.getDialogPane().setContent(list);
        dialog.setResizable(true);
        dialog.show();
    }

    private void configure(Alert dialog, String title) {
        dialog.initOwner(owner);
        dialog.setTitle(messages.text("app.title"));
        dialog.setHeaderText(messages.text(title));
    }
}
