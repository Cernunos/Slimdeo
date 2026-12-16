// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;
import cernunos.slimdeo.application.batch.PreparationDiagnostics;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Scope;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Snapshot;

/** Short independent state lock: observations can be saved while restoration holds the queue lock. */
public final class LocalPreparationDiagnostics implements PreparationDiagnostics.Store {
    private static final int LIMIT = 16 * 1024;
    private final Path directory;

    public LocalPreparationDiagnostics(Optional<Path> stateDirectory) {
        this.directory = stateDirectory.orElseGet(LocalStateFiles::defaultDirectory);
    }

    @Override
    public void begin(Snapshot snapshot) throws IOException {
        try (var files = LocalStateFiles.openDiagnostics(directory)) {
            var scope = snapshot.scope();
            var old = files.readBytes(scope.fileName(), LIMIT);
            if (old.isPresent()) {
                files.replace(scope.previousFileName(), old.orElseThrow(), LIMIT);
            }
            files.replace(scope.fileName(), encode(snapshot), LIMIT);
        }
    }

    @Override
    public boolean replace(Snapshot previous, Snapshot next) throws IOException {
        try (var files = LocalStateFiles.openDiagnostics(directory)) {
            String name = previous.scope().fileName();
            var current = files.readBytes(name, LIMIT);
            if (current.isEmpty() || !Arrays.equals(current.orElseThrow(), encode(previous))) {
                return false;
            }
            files.replace(name, encode(next), LIMIT);
            return true;
        }
    }

    static void purge(Path directory) throws IOException {
        try (var files = LocalStateFiles.openDiagnostics(directory)) {
            for (Scope scope : Scope.values()) {
                files.delete(scope.fileName());
                files.delete(scope.previousFileName());
            }
            files.clearTemporary();
        }
    }

    private static byte[] encode(Snapshot snapshot) throws IOException {
        var text = new StringWriter();
        try (var writer = new BufferedWriter(text)) {
            BatchDiagnosticJson.write(writer, snapshot.fields());
        }
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }
}
