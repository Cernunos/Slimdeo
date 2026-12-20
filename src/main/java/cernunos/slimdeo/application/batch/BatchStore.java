// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import cernunos.slimdeo.application.history.AttemptHistory;
import cernunos.slimdeo.application.history.StoredAttempt;

/** Machine-local state. One lock covers a complete start, resume or maintenance operation. */
public interface BatchStore {
    Path executionCheckpointPath();

    Locked open() throws IOException;

    interface Locked extends AutoCloseable {
        Optional<StoredBatch> load() throws IOException;

        List<BatchHistory.Entry> history() throws IOException;

        Optional<StoredBatch> loadArchived(UUID id) throws IOException;

        /** Records the current report before releasing the active slot. */
        void archiveActive(UUID expectedId, Instant archivedAt) throws IOException;

        void deleteArchived(UUID id) throws IOException;

        void replace(StoredBatch batch) throws IOException;

        void saveExecutionOrder(UUID batchId, List<Integer> order) throws IOException;

        void saveRow(UUID batchId, int index, StoredRow row) throws IOException;

        void record(StoredAttempt attempt) throws IOException;

        void saveExecutionCheckpoint(ExecutionCheckpoint.Snapshot checkpoint) throws IOException;

        AttemptHistory.Journal readAttemptHistory() throws IOException;

        /** Bounded full-file observations for local CRF guidance during this locked run. */
        default List<AttemptHistory.Observation> recentEncodingObservations() throws IOException {
            return List.of();
        }

        void export(Path destination) throws IOException;

        void exportDiagnosticReport(Path destination, BatchDiagnosticReport report) throws IOException;

        void purgeAttempts() throws IOException;

        void purge() throws IOException;

        @Override
        void close() throws IOException;
    }
}
