// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.util.StringConverter;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.batch.BatchOutcome.Outcome;

/** Result actions follow the selected plan identities whenever the table is sorted or filtered. */
final class BatchResultControls {
    private final Messages messages;
    private final BatchTable rows;
    private final OriginalsDialog originals;
    private final ChoiceBox<Optional<Outcome>> filter = new ChoiceBox<>();
    private final MenuButton actions = new MenuButton();
    private final MenuItem source = new MenuItem();
    private final MenuItem open = new MenuItem();
    private final MenuItem folder = new MenuItem();
    private final MenuItem copySource = new MenuItem();
    private final MenuItem copyOutput = new MenuItem();
    private final MenuItem retry = new MenuItem();
    private final MenuItem exportReport = new MenuItem();
    private final MenuItem archiveOriginals = new MenuItem();
    private final MenuItem trashOriginals = new MenuItem();
    private final Button compare = new Button();
    private final HBox bar;
    private Optional<UUID> batchId = Optional.empty();

    BatchResultControls(Messages messages, BatchTable rows, OriginalsDialog originals,
                        Consumer<UUID> openSource, Consumer<UUID> openOutput,
                        Consumer<UUID> showFolder, Consumer<List<UUID>> prepareRetry, Runnable comparePassage,
                        Consumer<Boolean> clipboardFeedback, Consumer<UUID> exportBatchReport) {
        this.messages = messages;
        this.rows = rows;
        this.originals = originals;
        var choices = new ArrayList<Optional<Outcome>>();
        choices.add(Optional.empty());
        for (var outcome : Outcome.values()) {
            choices.add(Optional.of(outcome));
        }
        filter.getItems().setAll(choices);
        filter.setId("batch-result-filter");
        filter.setConverter(new StringConverter<>() {
            @Override
            public String toString(Optional<Outcome> value) {
                return value == null ? "" : messages.text("batch.filter." + value.map(Outcome::name).orElse("ALL"));
            }

            @Override
            public Optional<Outcome> fromString(String value) {
                throw new UnsupportedOperationException("The choice is read-only");
            }
        });
        filter.getSelectionModel().selectFirst();
        filter.valueProperty().addListener((property, previous, next) -> rows.filter(next == null ? Optional.empty() : next));
        var filterLabel = new Label(messages.text("batch.filter.label"));
        filterLabel.setLabelFor(filter);

        configureSelectedActions(openSource, openOutput, showFolder, prepareRetry, clipboardFeedback);
        exportReport.setId("batch-result-export-report");
        exportReport.setText(messages.text("batch.report.export"));
        exportReport.setOnAction(event -> batchId.ifPresent(exportBatchReport));
        configureOriginalActions();
        actions.setText(messages.text("batch.action.menu"));
        actions.setId("batch-result-actions");
        actions.setAccessibleText(messages.text("batch.action.help"));
        actions.setTooltip(new Tooltip(messages.text("batch.action.help")));
        actions.getItems().setAll(open, source, folder, new SeparatorMenuItem(), copySource, copyOutput,
                new SeparatorMenuItem(), retry, exportReport, new SeparatorMenuItem(), archiveOriginals, trashOriginals);

        compare.setId("batch-compare-passage");
        compare.setText(messages.text("passage.compare"));
        compare.setAccessibleHelp(messages.text("passage.compareHelp"));
        compare.setOnAction(event -> comparePassage.run());
        var spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        bar = new HBox(8, filterLabel, filter, spacer, actions, compare);
        bar.setId("batch-result-controls");
        bar.setAlignment(Pos.CENTER_LEFT);
    }

    private void configureOriginalActions() {
        archiveOriginals.setId("batch-result-archive-originals");
        archiveOriginals.setText(messages.text("batch.originals.action"));
        archiveOriginals.setOnAction(event -> batchId.ifPresent(id -> originals.showArchive(actions.getScene().getWindow(), id)));
        trashOriginals.setId("batch-result-trash-originals");
        trashOriginals.setText(messages.text("batch.originals.trash.action"));
        trashOriginals.setOnAction(event -> batchId.ifPresent(id -> originals.showTrash(actions.getScene().getWindow(), id)));
    }

    private void configureSelectedActions(Consumer<UUID> openSource, Consumer<UUID> openOutput, Consumer<UUID> showFolder,
                                          Consumer<List<UUID>> prepareRetry, Consumer<Boolean> clipboardFeedback) {
        source.setId("batch-result-source");
        source.setText(messages.text("batch.action.source"));
        source.setOnAction(event -> primarySelection().map(BatchTable.SelectedRow::id).ifPresent(openSource));
        open.setId("batch-result-open");
        open.setText(messages.text("batch.action.open"));
        open.setOnAction(event -> primarySelection().map(BatchTable.SelectedRow::id).ifPresent(openOutput));
        folder.setId("batch-result-folder");
        folder.setText(messages.text("batch.action.folder"));
        folder.setOnAction(event -> primarySelection().map(BatchTable.SelectedRow::id).ifPresent(showFolder));
        copySource.setId("batch-result-copy-source");
        copySource.setText(messages.text("batch.action.copySource"));
        copySource.setOnAction(event -> primarySelection().ifPresent(row ->
                clipboardFeedback.accept(copy(row.entry().source()))));
        copyOutput.setId("batch-result-copy-output");
        copyOutput.setText(messages.text("batch.action.copyOutput"));
        copyOutput.setOnAction(event -> primarySelection().flatMap(row -> row.entry().destination()).ifPresent(path ->
                clipboardFeedback.accept(copy(path))));
        retry.setId("batch-result-retry");
        retry.setText(messages.text("batch.action.retry"));
        retry.setOnAction(event -> prepareRetry.accept(rows.selectedResults().stream()
                .map(BatchTable.SelectedRow::id).toList()));
    }

    HBox control() {
        return bar;
    }

    Button compareButton() {
        return compare;
    }

    OriginalsDialog originals() {
        return originals;
    }

    void resetFilter() {
        filter.getSelectionModel().selectFirst();
    }

    void refresh(boolean busy, boolean allowsRetry, boolean treatsVideo, Optional<Snapshot> snapshot) {
        var selected = rows.selectedResults();
        var primary = primarySelection();
        boolean usesLut = primary.flatMap(row -> row.entry().recipeOverride())
                .map(recipe -> recipe.videoTreatment().lut().isPresent()).orElse(treatsVideo);
        source.setDisable(busy || primary.isEmpty());
        open.setDisable(busy || primary.filter(row -> row.outcome() == Outcome.SAVED).isEmpty());
        folder.setDisable(busy || primary.filter(row -> row.entry().destination().isPresent()).isEmpty());
        copySource.setDisable(busy || primary.isEmpty());
        copyOutput.setDisable(busy || primary.flatMap(row -> row.entry().destination()).isEmpty());
        retry.setDisable(busy || !allowsRetry || selected.isEmpty()
                || selected.stream().anyMatch(row -> !retryable(row.outcome())));
        refreshReportActions(busy, snapshot);
        filter.setDisable(busy);
        var passage = rows.selectedPassage();
        compare.setVisible(!usesLut);
        compare.setManaged(!usesLut);
        compare.setDisable(busy || usesLut || passage.isEmpty());
        compare.setAccessibleText(passage.map(selection -> compare.getText() + " " + messages.passageRange(selection.report()))
                .orElse(compare.getText()));
    }

    private void refreshReportActions(boolean busy, Optional<Snapshot> snapshot) {
        batchId = snapshot.map(Snapshot::id);
        exportReport.setDisable(busy || batchId.isEmpty());
        boolean originalsDisabled = busy || snapshot.filter(OriginalsDialog::available).isEmpty();
        archiveOriginals.setDisable(originalsDisabled);
        trashOriginals.setDisable(originalsDisabled);
        actions.setDisable(exportReport.isDisable());
    }

    private Optional<BatchTable.SelectedRow> primarySelection() {
        var selection = rows.selectedResults();
        return selection.size() == 1 ? Optional.of(selection.getFirst()) : Optional.empty();
    }

    private static boolean copy(Path path) {
        var content = new ClipboardContent();
        content.putString(path.toString());
        return Clipboard.getSystemClipboard().setContent(content);
    }

    private static boolean retryable(Outcome outcome) {
        return switch (outcome) {
            case MISSING, REPLACED, REJECTED, CONFLICT, FAILED, INCOMPLETE, BLOCKED -> true;
            case SAVED, UNAVAILABLE, UNVERIFIED -> false;
        };
    }
}
