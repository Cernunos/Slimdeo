// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.util.function.Consumer;
import cernunos.slimdeo.application.files.ReadProgress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import cernunos.slimdeo.application.batch.BatchActionException.Reason;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.PassagePreview;
import cernunos.slimdeo.application.desktop.DesktopFiles;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.batch.FileIdentity;

/** Revalidates the files selected from a durable report before a user action. */
final class BatchReportActions {
    record Row(Entry entry, StoredRow state) {
    }

    private final BatchFiles files;
    private final Optional<DesktopFiles> desktop;

    BatchReportActions(BatchFiles files, Optional<DesktopFiles> desktop) {
        this.files = files;
        this.desktop = desktop;
    }

    static StoredBatch report(BatchStore.Locked locked, UUID batchId) throws IOException {
        var archived = locked.loadArchived(batchId);
        if (archived.isPresent()) {
            return archived.orElseThrow();
        }
        return locked.load().filter(batch -> batch.id().equals(batchId))
                .orElseThrow(() -> new BatchStoreException(BatchStoreException.Reason.CHANGED));
    }

    static Row selectedRow(StoredBatch batch, UUID rowId) throws BatchStoreException {
        int index = batch.rowIds().indexOf(rowId);
        if (index < 0) {
            throw new BatchStoreException(BatchStoreException.Reason.CHANGED);
        }
        return rowAt(batch, index);
    }

    static Row rowAt(StoredBatch batch, int index) {
        return new Row(batch.plan().entries().get(index), batch.rows().get(index));
    }

    static List<Row> selectedRows(StoredBatch batch, List<UUID> rowIds) throws BatchActionException {
        var remaining = new HashSet<>(rowIds);
        if (remaining.isEmpty() || remaining.size() != rowIds.size()) {
            throw new BatchActionException(Reason.RETRY_SELECTION_CHANGED);
        }
        var selected = new ArrayList<Row>(remaining.size());
        for (int index = 0; index < batch.rowIds().size() && !remaining.isEmpty(); index++) {
            if (remaining.remove(batch.rowIds().get(index))) {
                selected.add(rowAt(batch, index));
            }
        }
        if (!remaining.isEmpty()) {
            throw new BatchActionException(Reason.RETRY_SELECTION_CHANGED);
        }
        return List.copyOf(selected);
    }

    void openPublished(Row row) throws IOException, InterruptedException {
        openVideo(requirePublishedOutput(row));
    }

    Path requirePublishedOutput(Row row) throws BatchActionException, InterruptedException {
        if (row.state().phase() != Phase.PUBLISHED) {
            throw new BatchActionException(Reason.OUTPUT_UNAVAILABLE);
        }
        Path destination = row.entry().destination().orElseThrow();
        var before = outputIdentity(destination);
        switch (inspectOutput(row)) {
            case MATCHES -> { }
            case MISSING -> throw new BatchActionException(Reason.OUTPUT_MISSING);
            case REPLACED -> throw new BatchActionException(Reason.OUTPUT_REPLACED);
            case UNAVAILABLE -> throw new BatchActionException(Reason.OUTPUT_UNAVAILABLE);
        }
        if (before.isEmpty() || !before.equals(outputIdentity(destination))) {
            throw new BatchActionException(Reason.OUTPUT_UNAVAILABLE);
        }
        return destination;
    }

    void openSource(Row row) throws IOException, InterruptedException {
        if (row.entry().sourceIdentity().isEmpty()) {
            throw new BatchActionException(Reason.SOURCE_UNAVAILABLE);
        }
        openVideo(verifiedSource(row).canonicalPath());
    }

    void showDestinationFolder(Row row) throws IOException {
        var folder = row.entry().destination().map(Path::getParent)
                .filter(parent -> row.entry().outputRoot().filter(root -> parent.startsWith(root.normalize())).isPresent())
                .orElseThrow(() -> new BatchActionException(Reason.FOLDER_UNAVAILABLE));
        boolean available;
        try {
            available = files.isImportDirectory(folder);
        } catch (IOException | SecurityException unavailable) {
            throw new BatchActionException(Reason.FOLDER_UNAVAILABLE, unavailable);
        }
        if (!available) {
            throw new BatchActionException(Reason.FOLDER_UNAVAILABLE);
        }
        var platform = desktop();
        try {
            platform.openFolder(folder);
        } catch (IOException unavailable) {
            throw new BatchActionException(Reason.DESKTOP_UNAVAILABLE, unavailable);
        }
    }

    FileIdentity retrySource(Row row) throws IOException, InterruptedException {
        return retrySource(row, ignored -> { });
    }

    FileIdentity retrySource(Row row, Consumer<ReadProgress> read) throws IOException, InterruptedException {
        if (row.state().phase() == Phase.PUBLISHED || row.state().phase() == Phase.PREPARED) {
            var status = inspectOutput(row, read);
            if (status == PublishedOutputStatus.MATCHES || status == PublishedOutputStatus.UNAVAILABLE) {
                throw new BatchActionException(Reason.RETRY_INELIGIBLE);
            }
        }
        return verifiedSource(row, read);
    }

    PublishedOutputStatus inspectOutput(Row row) throws InterruptedException {
        return inspectOutput(row, ignored -> { });
    }

    /** Clears the last file's percentage while the next integrity operation is not yet measured. */
    PublishedOutputStatus inspectRecoveryOutput(Row row, Consumer<RunPreparation> observations)
            throws InterruptedException {
        var phase = new RunPreparation(RunPreparation.Phase.RECOVER_QUEUE);
        observations.accept(phase);
        try {
            return inspectOutput(row, read -> observations.accept(phase.reading(read)));
        } finally {
            observations.accept(phase);
        }
    }

    PublishedOutputStatus inspectOutput(Row row, Consumer<ReadProgress> read) throws InterruptedException {
        return files.inspectPublishedOutput(row.entry().outputRoot().orElseThrow(), row.entry().destination().orElseThrow(),
                row.state().outputSha256().orElseThrow(), row.state().result().orElseThrow().candidateBytes(),
                value -> read.accept(value.withPurpose(ReadProgress.Purpose.OUTPUT)));
    }

    PassagePreview.Comparison compare(StoredBatch batch, Row row, PassagePreview preview,
                                      PassagePreview.Position position) throws IOException, InterruptedException {
        var passage = row.state().result().flatMap(Av1ConversionResult::passage);
        if (row.state().phase() != Phase.PUBLISHED || passage.isEmpty()) {
            throw new BatchStoreException(BatchStoreException.Reason.CHANGED);
        }
        if (row.entry().recipeOr(batch.defaultRecipe()).videoTreatment().lut().isPresent()) {
            throw new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_LUT_UNAVAILABLE);
        }
        Path destination = row.entry().destination().orElseThrow();
        var output = previewIdentity(destination);
        FileIdentity source;
        try {
            source = verifiedSource(row);
        } catch (BatchActionException changed) {
            throw new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED, changed);
        }
        if (row.state().sourceSha256().isEmpty() || inspectOutput(row) != PublishedOutputStatus.MATCHES
                || !output.equals(previewIdentity(destination))) {
            throw new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED);
        }
        var comparison = preview.compare(source.canonicalPath(), destination, passage.orElseThrow(), position);
        if (!source.equals(previewIdentity(row.entry().source())) || !output.equals(previewIdentity(destination))) {
            throw new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED);
        }
        return comparison;
    }

    FileIdentity verifiedSource(Row row) throws IOException, InterruptedException {
        return verifiedSource(row, ignored -> { });
    }

    private FileIdentity verifiedSource(Row row, Consumer<ReadProgress> read) throws IOException, InterruptedException {
        var path = row.entry().source();
        var observed = sourceIdentity(path);
        var recorded = row.entry().sourceIdentity();
        var proof = row.state().sourceSha256();
        if (recorded.filter(old -> !old.canonicalPath().equals(observed.canonicalPath())
                || (proof.isEmpty() && !old.equals(observed))).isPresent()) {
            throw new BatchActionException(Reason.SOURCE_CHANGED);
        }
        if (proof.isPresent()) {
            String fingerprint;
            try {
                fingerprint = files.sha256(observed.canonicalPath(), read);
            } catch (IOException | SecurityException unavailable) {
                throw unavailableSource(unavailable);
            }
            if (!proof.orElseThrow().equals(fingerprint) || !observed.equals(sourceIdentity(path))) {
                throw new BatchActionException(Reason.SOURCE_CHANGED);
            }
        }
        return observed;
    }

    private FileIdentity sourceIdentity(Path path) throws BatchActionException {
        Optional<FileIdentity> observed;
        try {
            observed = files.sourceIdentity(path);
        } catch (IOException | SecurityException unavailable) {
            throw unavailableSource(unavailable);
        }
        return observed.orElseThrow(() -> new BatchActionException(Reason.SOURCE_UNAVAILABLE));
    }

    private static BatchActionException unavailableSource(Exception cause) {
        var reason = cause instanceof ConversionPreflightException preflight
                && preflight.reason() == ConversionPreflightException.Reason.SOURCE_DOWNLOAD_REQUIRED
                ? Reason.SOURCE_DOWNLOAD_REQUIRED : Reason.SOURCE_UNAVAILABLE;
        return new BatchActionException(reason, cause);
    }

    private FileIdentity previewIdentity(Path path) throws ConversionPreflightException {
        try {
            return sourceIdentity(path);
        } catch (BatchActionException changed) {
            throw new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED, changed);
        }
    }

    private Optional<FileIdentity> outputIdentity(Path path) {
        try {
            return files.sourceIdentity(path);
        } catch (IOException | SecurityException unavailable) {
            return Optional.empty();
        }
    }

    private DesktopFiles desktop() throws BatchActionException {
        return desktop.orElseThrow(() -> new BatchActionException(Reason.DESKTOP_UNAVAILABLE));
    }

    private void openVideo(Path path) throws IOException {
        var platform = desktop();
        try {
            platform.openVideo(path);
        } catch (IOException unavailable) {
            throw new BatchActionException(Reason.DESKTOP_UNAVAILABLE, unavailable);
        }
    }
}
