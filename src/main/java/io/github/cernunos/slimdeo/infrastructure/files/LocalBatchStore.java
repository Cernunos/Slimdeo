// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import io.github.cernunos.slimdeo.application.AttemptHistory.Journal;
import io.github.cernunos.slimdeo.application.BatchHistory;
import io.github.cernunos.slimdeo.application.BatchStore;
import io.github.cernunos.slimdeo.application.BatchStoreException;
import io.github.cernunos.slimdeo.application.BatchStoreException.Reason;
import io.github.cernunos.slimdeo.application.StoredAttempt;
import io.github.cernunos.slimdeo.application.StoredBatch;
import io.github.cernunos.slimdeo.application.StoredRow;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;
import io.github.cernunos.slimdeo.infrastructure.files.BatchStateCodec.Snapshot;

import static io.github.cernunos.slimdeo.infrastructure.files.BatchStateCodec.MAX_ROW_BYTES;
import static io.github.cernunos.slimdeo.infrastructure.files.BatchStateCodec.MAX_SNAPSHOT_BYTES;

/** Machine-local queue, saved reports and attempt history, independent of video directories. */
public final class LocalBatchStore implements BatchStore {
    private static final String ACTIVE = "batch.properties";

    private final Path directory;

    public LocalBatchStore() {
        this(defaultDirectory());
    }

    public LocalBatchStore(Path directory) {
        this.directory = directory;
    }

    @Override
    public Locked open() throws IOException {
        try {
            return new Session(LocalStateFiles.open(directory), directory);
        } catch (BatchStoreException failure) {
            throw failure;
        } catch (IOException | SecurityException inaccessible) {
            throw new BatchStoreException(Reason.WRITE_FAILED, inaccessible);
        }
    }

    static Path defaultDirectory() {
        Path home = Path.of(System.getProperty("user.home"));
        if (File.separatorChar == '\\') {
            Path local = directoryFromEnvironment("LOCALAPPDATA").orElse(home.resolve("AppData").resolve("Local"));
            return local.resolve("Slimdeo");
        }
        Path state = directoryFromEnvironment("XDG_STATE_HOME").orElse(home.resolve(".local").resolve("state"));
        return state.resolve("slimdeo");
    }

    private static Optional<Path> directoryFromEnvironment(String name) {
        try {
            return Optional.ofNullable(System.getenv(name)).map(Path::of).filter(Path::isAbsolute);
        } catch (InvalidPathException invalid) {
            return Optional.empty();
        }
    }

    private static final class Session implements Locked {
        private final LocalStateFiles files;
        private final LocalAttemptJournal journal;
        private final LocalBatchArchive archive;
        private final WorkspaceRecovery workspaces;
        private Optional<Snapshot> cachedSnapshot;

        private Session(LocalStateFiles files, Path directory) {
            this.files = files;
            journal = new LocalAttemptJournal(files);
            archive = new LocalBatchArchive(files);
            workspaces = new WorkspaceRecovery(directory);
        }

        @Override
        public Optional<StoredBatch> load() throws IOException {
            var active = snapshot();
            if (active.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(loadRows(active.orElseThrow()));
        }

        private StoredBatch loadRows(Snapshot snapshot) throws IOException {
            StoredBatch batch = snapshot.batch();
            var rows = new ArrayList<StoredRow>(batch.rows());
            try {
                for (int index = 0; index < rows.size(); index++) {
                    var stored = files.read(rowName(snapshot, index), MAX_ROW_BYTES);
                    if (stored.isPresent()) {
                        rows.set(index, BatchStateCodec.decodeRow(stored.orElseThrow(), batch.id(), index,
                                batch.rowIds().get(index)));
                    }
                    requireMatchingRow(batch, index, rows.get(index));
                }
                return batch.withRows(rows);
            } catch (IOException | IllegalArgumentException malformed) {
                throw new BatchStoreException(Reason.CORRUPT, malformed);
            }
        }

        @Override
        public void replace(StoredBatch batch) throws IOException {
            var previous = snapshot();
            var next = new Snapshot(UUID.randomUUID(), batch);
            for (int index = 0; index < batch.rows().size(); index++) {
                requireMatchingRow(batch, index, batch.rows().get(index));
            }
            persist(() -> {
                boolean keepPrevious = previous.isPresent() && archive.keepsRows(previous.orElseThrow());
                files.replace(ACTIVE, BatchStateCodec.encodeSnapshot(next), MAX_SNAPSHOT_BYTES);
                cachedSnapshot = Optional.of(next);
                if (!keepPrevious && previous.isPresent()) {
                    archive.deleteRows(previous.orElseThrow().generation());
                }
            });
        }

        @Override
        public void saveExecutionOrder(UUID batchId, List<Integer> order) throws IOException {
            var previous = snapshot().filter(active -> active.batch().id().equals(batchId))
                    .orElseThrow(() -> new BatchStoreException(Reason.CHANGED));
            var next = new Snapshot(previous.generation(), previous.batch().withExecutionOrder(order));
            persist(() -> {
                files.replace(ACTIVE, BatchStateCodec.encodeSnapshot(next), MAX_SNAPSHOT_BYTES);
                cachedSnapshot = Optional.of(next);
            });
        }

        @Override
        public void saveRow(UUID batchId, int index, StoredRow row) throws IOException {
            Snapshot snapshot = currentBatch(batchId, index);
            requireMatchingRow(snapshot.batch(), index, row);
            persist(() -> files.replace(rowName(snapshot, index),
                    BatchStateCodec.encodeRow(batchId, index, snapshot.batch().rowIds().get(index), row), MAX_ROW_BYTES));
        }

        @Override
        public void record(StoredAttempt attempt) throws IOException {
            Snapshot snapshot = currentBatch(attempt.batchId(), attempt.rowIndex());
            var recipe = snapshot.batch().recipeFor(attempt.rowIndex());
            if (attempt.targetVmaf() != recipe.targetVmaf()
                    || attempt.audioMode() != recipe.audioMode()
                    || attempt.lutApplied() != recipe.videoTreatment().lut().isPresent()) {
                throw new BatchStoreException(Reason.CHANGED);
            }
            persist(() -> journal.record(attempt));
        }

        @Override
        public Journal readAttemptHistory() throws IOException {
            return journal.readHistory();
        }

        @Override
        public void export(Path destination) throws IOException {
            try {
                journal.export(destination);
            } catch (BatchStoreException | FileAlreadyExistsException failure) {
                throw failure;
            } catch (IOException | UnsupportedOperationException failure) {
                throw new BatchStoreException(Reason.WRITE_FAILED, failure);
            }
        }

        @Override
        public List<BatchHistory.Entry> history() throws IOException {
            Optional<Snapshot> active;
            try {
                active = snapshot();
            } catch (BatchStoreException corruptActive) {
                if (corruptActive.reason() != Reason.CORRUPT) {
                    throw corruptActive;
                }
                // Reading saved reports does not depend on the active batch being decodable.
                return archive.history(Optional.empty(), false);
            }
            return archive.history(active, true);
        }

        @Override
        public Optional<StoredBatch> loadArchived(UUID id) throws IOException {
            Optional<UUID> activeId;
            try {
                activeId = snapshot().map(active -> active.batch().id());
            } catch (BatchStoreException corruptActive) {
                if (corruptActive.reason() != Reason.CORRUPT) {
                    throw corruptActive;
                }
                activeId = Optional.empty();
            }
            var saved = archive.load(id, activeId);
            return saved.isPresent() ? Optional.of(loadRows(saved.orElseThrow())) : Optional.empty();
        }

        @Override
        public void archiveActive(UUID expectedId, Instant archivedAt) throws IOException {
            var active = snapshot().filter(saved -> saved.batch().id().equals(expectedId))
                    .orElseThrow(() -> new BatchStoreException(Reason.CHANGED));
            var completed = loadRows(active);
            persist(() -> {
                archive.save(active, completed, archivedAt);
                clearActive();
            });
        }

        @Override
        public void deleteArchived(UUID id) throws IOException {
            var active = snapshot();
            persist(() -> archive.delete(id, active));
        }

        @Override
        public void purgeAttempts() throws IOException {
            persist(journal::purge);
        }

        @Override
        public void purge() throws IOException {
            persist(() -> {
                clearActive();
                archive.purge();
                LocalLanguagePreferences.clear(files);
                LocalSleepPreference.clear(files);
                LocalFolderCollections.clear(files);
                files.clearTemporary();
            });
            purgeAttempts();
            persist(workspaces::forget);
        }

        private void clearActive() throws IOException {
            files.delete(ACTIVE);
            cachedSnapshot = Optional.empty();
        }

        @Override
        public void close() throws IOException {
            files.close();
            cachedSnapshot = null;
        }

        private Optional<Snapshot> snapshot() throws IOException {
            if (cachedSnapshot == null) {
                try {
                    var data = files.read(ACTIVE, MAX_SNAPSHOT_BYTES);
                    cachedSnapshot = data.isPresent()
                            ? Optional.of(BatchStateCodec.decodeSnapshot(data.orElseThrow())) : Optional.empty();
                } catch (IOException malformed) {
                    throw new BatchStoreException(Reason.CORRUPT, malformed);
                }
            }
            return cachedSnapshot;
        }

        private Snapshot currentBatch(UUID id, int index) throws IOException {
            return snapshot().filter(active -> active.batch().id().equals(id)
                            && index >= 0 && index < active.batch().rows().size())
                    .orElseThrow(() -> new BatchStoreException(Reason.CHANGED));
        }

        private static void requireMatchingRow(StoredBatch batch, int index, StoredRow row) {
            var entry = batch.plan().entries().get(index);
            if ((row.phase() == Phase.BLOCKED) == entry.ready()) {
                throw new IllegalArgumentException("Saved row eligibility differs from the plan");
            }
            if (row.result().filter(result -> result.targetVmaf() != batch.recipeFor(index).targetVmaf()
                    || entry.destination().filter(result.destination()::equals).isEmpty()).isPresent()) {
                throw new IllegalArgumentException("Saved row result differs from the plan");
            }
        }

        private static String rowName(Snapshot snapshot, int index) {
            return "row-" + snapshot.generation() + "-" + index + ".properties";
        }

        private static void persist(Write write) throws IOException {
            try {
                write.perform();
            } catch (BatchStoreException failure) {
                throw failure;
            } catch (IOException | SecurityException failure) {
                throw new BatchStoreException(Reason.WRITE_FAILED, failure);
            }
        }
    }

    @FunctionalInterface
    private interface Write {
        void perform() throws IOException;
    }
}
