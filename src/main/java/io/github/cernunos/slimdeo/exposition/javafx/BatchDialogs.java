// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.io.File;
import java.nio.file.Path;
import java.util.Optional;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.TextArea;
import javafx.stage.FileChooser;
import javafx.stage.Window;

final class BatchDialogs {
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

    Optional<Path> chooseJournalExport() {
        var chooser = new FileChooser();
        chooser.setTitle(messages.text("batch.journal.exportTitle"));
        chooser.setInitialFileName("slimdeo-attempts.csv");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(messages.text("batch.journal.csv"), "*.csv"));
        return Optional.ofNullable(chooser.showSaveDialog(owner)).map(File::toPath);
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
        var text = new TextArea(report);
        text.setId("desktop-report");
        text.setAccessibleText(messages.text(title));
        text.setEditable(false);
        text.setWrapText(true);
        text.setPrefColumnCount(54);
        text.setPrefRowCount(9);
        dialog.getDialogPane().setContent(text);
        dialog.setResizable(true);
        dialog.setOnShown(event -> text.requestFocus());
        dialog.show();
    }

    private void configure(Alert dialog, String title) {
        dialog.initOwner(owner);
        dialog.setTitle(messages.text("app.title"));
        dialog.setHeaderText(messages.text(title));
    }
}
