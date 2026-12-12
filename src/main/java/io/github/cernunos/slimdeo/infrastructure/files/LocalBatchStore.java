// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import io.github.cernunos.slimdeo.application.AttemptHistory.Journal;
import io.github.cernunos.slimdeo.application.BatchStore;
import io.github.cernunos.slimdeo.application.BatchStoreException;
import io.github.cernunos.slimdeo.application.BatchStoreException.Reason;
import io.github.cernunos.slimdeo.application.StoredAttempt;
import io.github.cernunos.slimdeo.application.StoredBatch;
import io.github.cernunos.slimdeo.application.StoredRow;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;
import io.github.cernunos.slimdeo.infrastructure.files.BatchStateCodec.Snapshot;

/** Machine-local queue and attempt history. The queue lives independently of video directories. */
public final class LocalBatchStore implements BatchStore {
    private static final String ACTIVE = "batch.properties";
    private static final Pattern ROW_NAME = Pattern.compile(
            "row-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}-[0-9]+\\.properties");
    private static final int MAX_SNAPSHOT_BYTES = 64 * 1024 * 1024;
    private static final int MAX_ROW_BYTES = 64 * 1024;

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
        private final WorkspaceRecovery workspaces;
        private Optional<Snapshot> cachedSnapshot;

        private Session(LocalStateFiles files, Path directory) {
            this.files = files;
            journal = new LocalAttemptJournal(files);
            workspaces = new WorkspaceRecovery(directory);
        }

        @Override
        public Optional<StoredBatch> load() throws IOException {
            var active = snapshot();
            if (active.isEmpty()) {
                return Optional.empty();
            }
            Snapshot snapshot = active.orElseThrow();
            StoredBatch batch = snapshot.batch();
            var rows = new ArrayList<StoredRow>(batch.rows());
            try {
                for (int index = 0; index < rows.size(); index++) {
                    var stored = files.read(rowName(snapshot, index), MAX_ROW_BYTES);
                    if (stored.isPresent()) {
                        rows.set(index, BatchStateCodec.decodeRow(stored.orElseThrow(), batch.id(), index));
                    }
                    requireMatchingRow(batch, index, rows.get(index));
                }
                return Optional.of(new StoredBatch(batch.id(), batch.targetVmaf(), batch.plan(), rows, batch.audioMode(),
                        batch.videoTreatment()));
            } catch (IOException | IllegalArgumentException malformed) {
                throw new BatchStoreException(Reason.CORRUPT, malformed);
            }
        }

        @Override
        public void replace(StoredBatch batch) throws IOException {
            var next = new Snapshot(UUID.randomUUID(), batch);
            for (int index = 0; index < batch.rows().size(); index++) {
                requireMatchingRow(batch, index, batch.rows().get(index));
            }
            persist(() -> {
                files.replace(ACTIVE, BatchStateCodec.encodeSnapshot(next), MAX_SNAPSHOT_BYTES);
                cachedSnapshot = Optional.of(next);
                deleteRowsExcept("row-" + next.generation() + "-");
            });
        }

        @Override
        public void saveRow(UUID batchId, int index, StoredRow row) throws IOException {
            Snapshot snapshot = currentBatch(batchId, index);
            requireMatchingRow(snapshot.batch(), index, row);
            persist(() -> files.replace(rowName(snapshot, index), BatchStateCodec.encodeRow(batchId, index, row),
                    MAX_ROW_BYTES));
        }

        @Override
        public void record(StoredAttempt attempt) throws IOException {
            Snapshot snapshot = currentBatch(attempt.batchId(), attempt.rowIndex());
            if (attempt.targetVmaf() != snapshot.batch().targetVmaf()
                    || attempt.audioMode() != snapshot.batch().audioMode()
                    || attempt.lutApplied() != snapshot.batch().videoTreatment().lut().isPresent()) {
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
        public void discard() throws IOException {
            persist(() -> {
                files.delete(ACTIVE);
                cachedSnapshot = Optional.empty();
                deleteRowsExcept("");
                files.clearTemporary();
            });
        }

        @Override
        public void purge() throws IOException {
            discard();
            persist(journal::purge);
            persist(workspaces::forget);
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
            if (row.result().filter(result -> result.targetVmaf() != batch.targetVmaf()
                    || entry.destination().filter(result.destination()::equals).isEmpty()).isPresent()) {
                throw new IllegalArgumentException("Saved row result differs from the plan");
            }
        }

        private static String rowName(Snapshot snapshot, int index) {
            return "row-" + snapshot.generation() + "-" + index + ".properties";
        }

        private void deleteRowsExcept(String prefix) throws IOException {
            for (String file : files.names(ROW_NAME.asMatchPredicate())) {
                if (prefix.isEmpty() || !file.startsWith(prefix)) {
                    files.delete(file);
                }
            }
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
