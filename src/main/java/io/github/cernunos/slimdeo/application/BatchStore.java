// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

/** Machine-local state. One lock covers a complete start, resume or maintenance operation. */
public interface BatchStore {
    Locked open() throws IOException;

    interface Locked extends AutoCloseable {
        Optional<StoredBatch> load() throws IOException;

        void replace(StoredBatch batch) throws IOException;

        void saveRow(UUID batchId, int index, StoredRow row) throws IOException;

        void record(StoredAttempt attempt) throws IOException;

        AttemptHistory.Journal readAttemptHistory() throws IOException;

        void export(Path destination) throws IOException;

        void discard() throws IOException;

        void purge() throws IOException;

        @Override
        void close() throws IOException;
    }
}
