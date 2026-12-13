// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javafx.beans.binding.Bindings;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputDialog;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Window;
import cernunos.slimdeo.application.collections.FolderCollection;
import cernunos.slimdeo.application.collections.FolderCollections;

/** Manages saved folder definitions and returns the collection chosen for a new preview. */
final class FolderCollectionsDialog {
    private static final Comparator<FolderCollection> BY_NAME =
            Comparator.comparing(FolderCollection::name, String.CASE_INSENSITIVE_ORDER);

    private final Messages messages;
    private final FolderCollections collections;
    private final List<Path> draftFolders;
    private final boolean draftRecursive;
    private final boolean draftContentSearch;
    private final boolean replaceDraft;
    private final Dialog<FolderCollection> dialog = new Dialog<>();
    private final ListView<FolderCollection> list = new ListView<>();
    private final TextArea paths = new TextArea();
    private final Label mode = new Label();
    private final Label status = new Label();
    private final Button create;
    private final Button rename;
    private final Button open;
    private final Button remove;
    private final Button close;
    private Task<?> operation;
    private boolean loaded;

    FolderCollectionsDialog(Window owner, Messages messages, FolderCollections collections, List<Path> draftFolders,
                            boolean draftRecursive, boolean draftContentSearch, boolean replaceDraft) {
        this.messages = messages;
        this.collections = collections;
        this.draftFolders = List.copyOf(draftFolders);
        this.draftRecursive = draftRecursive;
        this.draftContentSearch = draftContentSearch;
        this.replaceDraft = replaceDraft;

        dialog.initOwner(owner);
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.setTitle(messages.text("batch.collections.title"));
        dialog.setResizable(true);
        var pane = dialog.getDialogPane();
        pane.setId("batch-collections-dialog");
        pane.setPrefSize(620, 420);
        pane.getStyleClass().add("slimdeo");
        pane.getStylesheets().add(FolderCollectionsDialog.class.getResource("/slimdeo.css").toExternalForm());

        create = action("create", this::createCollection);
        create.setAccessibleHelp(messages.text("batch.collections.createHelp"));
        rename = action("rename", () -> selected().ifPresent(this::renameCollection));
        open = action("open", () -> selected().ifPresent(this::openCollection));
        open.getStyleClass().add("primary-action");
        remove = action("remove", () -> selected().ifPresent(this::removeCollection));
        configureList();

        paths.setId("batch-collections-paths");
        paths.setEditable(false);
        paths.setWrapText(true);
        paths.setPrefRowCount(3);
        var pathsLabel = new Label(messages.text("batch.collections.paths"));
        pathsLabel.setLabelFor(paths);
        mode.setId("batch-collections-mode");
        mode.setWrapText(true);
        status.setId("batch-collections-status");
        status.setWrapText(true);
        status.visibleProperty().bind(status.textProperty().isNotEmpty());
        status.managedProperty().bind(status.visibleProperty());

        var actions = new FlowPane(8, 6, create, rename, remove, open);
        actions.setAlignment(Pos.CENTER_RIGHT);
        var details = new VBox(4, pathsLabel, paths, mode);
        pane.setContent(new VBox(10, list, details, actions, status));
        VBox.setVgrow(list, Priority.ALWAYS);
        var closeType = new ButtonType(messages.text("passage.close"), ButtonBar.ButtonData.CANCEL_CLOSE);
        pane.getButtonTypes().add(closeType);
        close = (Button) pane.lookupButton(closeType);
        dialog.setResultConverter(action -> null);
        // ListView consumes Escape as an edit shortcut, including for a read-only list.
        pane.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ESCAPE && !close.isDisabled()) {
                close.fire();
                event.consume();
            }
        });
        dialog.setOnCloseRequest(event -> {
            if (operation != null) {
                event.consume();
            }
        });
        dialog.setOnShown(event -> run(collections::list, saved -> {
            loaded = true;
            list.getItems().setAll(saved);
            list.getItems().sort(BY_NAME);
            list.getSelectionModel().selectFirst();
            updateActions();
            list.requestFocus();
        }));
        selectionChanged();
    }

    Optional<FolderCollection> show() {
        return dialog.showAndWait();
    }

    private Button action(String name, Runnable work) {
        var button = new Button(messages.text("batch.collections." + name));
        button.setId("batch-collections-" + name);
        button.setOnAction(event -> work.run());
        return button;
    }

    private void configureList() {
        list.setId("batch-collections-list");
        list.setAccessibleText(messages.text("batch.collections.title"));
        list.setPlaceholder(new Label(messages.text("batch.collections.empty")));
        list.setCellFactory(ignored -> new ListCell<>() {
            @Override
            protected void updateItem(FolderCollection value, boolean empty) {
                super.updateItem(value, empty);
                setText(empty || value == null ? null : value.name());
            }
        });
        list.getSelectionModel().selectedItemProperty().addListener((property, previous, next) -> selectionChanged());
        list.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ENTER && !open.isDisabled()) {
                open.fire();
                event.consume();
            }
        });
    }

    private Optional<FolderCollection> selected() {
        return Optional.ofNullable(list.getSelectionModel().getSelectedItem());
    }

    private void selectionChanged() {
        var selected = selected();
        paths.setText(selected.map(value -> value.folders().stream().map(Path::toString)
                .collect(Collectors.joining("\n"))).orElse(""));
        paths.positionCaret(0);
        mode.setText(selected.map(value -> messages.text(value.recursive() ? "batch.recursive" : "batch.collections.topLevel")
                + " · " + messages.text(value.contentSearch() ? "batch.import.byContent" : "batch.collections.byExtension"))
                .orElse(""));
        updateActions();
    }

    private void createCollection() {
        askName("create", "").ifPresent(name -> run(
                () -> collections.create(name, draftFolders, draftRecursive, draftContentSearch), this::showSaved));
    }

    private void renameCollection(FolderCollection collection) {
        askName("rename", collection.name()).ifPresent(name ->
                run(() -> collections.rename(collection.id(), name), this::showSaved));
    }

    private Optional<String> askName(String action, String initial) {
        var nameDialog = new TextInputDialog(initial);
        nameDialog.initOwner(dialogWindow());
        nameDialog.setTitle(messages.text("batch.collections." + action));
        nameDialog.setHeaderText(null);
        nameDialog.setContentText(messages.text("batch.collections.name"));
        nameDialog.getDialogPane().setId("batch-collections-name-dialog");
        var input = nameDialog.getEditor();
        input.setId("batch-collections-name");
        input.setAccessibleText(messages.text("batch.collections.name"));
        input.setAccessibleHelp(messages.text("batch.collections.nameHelp"));
        var apply = (Button) nameDialog.getDialogPane().lookupButton(ButtonType.OK);
        apply.setText(messages.text("batch.collections." + action));
        var cancel = (Button) nameDialog.getDialogPane().lookupButton(ButtonType.CANCEL);
        cancel.setText(messages.text("batch.selection.cancel"));
        apply.disableProperty().bind(Bindings.createBooleanBinding(
                () -> !FolderCollection.validName(input.getText()), input.textProperty()));
        nameDialog.setOnShown(event -> {
            input.requestFocus();
            input.selectAll();
        });
        return nameDialog.showAndWait();
    }

    private void showSaved(FolderCollection collection) {
        list.getItems().removeIf(value -> value.id().equals(collection.id()));
        list.getItems().add(collection);
        list.getItems().sort(BY_NAME);
        list.getSelectionModel().select(collection);
        list.scrollTo(collection);
        status.setText(messages.text("batch.collections.saved"));
        list.requestFocus();
    }

    private void openCollection(FolderCollection collection) {
        if (replaceDraft && !new BatchDialogs(dialogWindow(), messages).confirmOpenCollection()) {
            return;
        }
        run(collections::list, saved -> {
            Optional<FolderCollection> current = saved.stream().filter(value -> value.id().equals(collection.id())).findFirst();
            if (current.isPresent()) {
                dialog.setResult(current.orElseThrow());
                dialog.close();
            } else {
                forget(collection.id());
                status.setText(messages.text("batch.collections.error.MISSING"));
            }
        });
    }

    private void removeCollection(FolderCollection collection) {
        if (new BatchDialogs(dialogWindow(), messages).confirmRemoveCollection(collection.name())) {
            run(() -> {
                collections.remove(collection.id());
                return collection.id();
            }, removed -> {
                forget(removed);
                status.setText(messages.text("batch.collections.removed"));
            });
        }
    }

    private void forget(UUID id) {
        list.getItems().removeIf(value -> value.id().equals(id));
        if (selected().isEmpty()) {
            list.getSelectionModel().selectFirst();
        }
        list.requestFocus();
    }

    private <T> void run(Callable<T> work, Consumer<T> success) {
        var task = new Task<T>() {
            @Override
            protected T call() throws Exception {
                return work.call();
            }
        };
        operation = task;
        status.setText(messages.text("batch.collections.working"));
        updateActions();
        task.setOnSucceeded(event -> {
            operation = null;
            status.setText("");
            updateActions();
            success.accept(task.getValue());
        });
        task.setOnFailed(event -> {
            operation = null;
            status.setText(messages.collectionError(task.getException()));
            updateActions();
            list.requestFocus();
        });
        Thread.ofVirtual().name("slimdeo-folder-collections").start(task);
    }

    private void updateActions() {
        boolean busy = operation != null;
        boolean selected = selected().isPresent();
        list.setDisable(busy);
        paths.setDisable(!selected);
        create.setDisable(busy || !loaded || draftFolders.isEmpty());
        rename.setDisable(busy || !selected);
        open.setDisable(busy || !selected);
        remove.setDisable(busy || !selected);
        close.setDisable(busy);
    }

    private Window dialogWindow() {
        return dialog.getDialogPane().getScene().getWindow();
    }
}
