// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import cernunos.slimdeo.application.batch.ExecutionCheckpoint;
import cernunos.slimdeo.application.batch.PreparationDiagnostics;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Scope;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Status;
import cernunos.slimdeo.application.batch.RunPreparation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class LocalPreparationDiagnosticsTest {
    @TempDir Path directory;

    @Test
    void writesWhileQueueIsLockedAndPreservesExistingConversionEvidence() throws Exception {
        var conversion = directory.resolve(ExecutionCheckpoint.FILE_NAME);
        Files.writeString(conversion, "existing conversion evidence");
        try (var locked = new LocalBatchStore(directory).open()) {
            try (var diagnostics = new PreparationDiagnostics(new LocalPreparationDiagnostics(Optional.of(directory)))) {
                var launch = diagnostics.launch();
                assertTrue(Files.readString(directory.resolve(Scope.LAUNCH.fileName())).contains("IN_PROGRESS"));
                launch.finish(Status.COMPLETE);
                var restore = diagnostics.start(Scope.RESTORE);
                restore.observe(new RunPreparation(RunPreparation.Phase.RECOVER_QUEUE));
                restore.finish(Status.FAILED);
            }
            assertTrue(Files.readString(directory.resolve(Scope.RESTORE.fileName())).contains("FAILED"));
            assertEquals("existing conversion evidence", Files.readString(conversion));
            assertFalse(Files.exists(directory.resolve(".diagnostic-write.tmp")));
        }
    }

    @Test
    void rotatesOnePreviousReceiptProtectsAgainstLateProcessAndPurgesOnlyOwnedState() throws Exception {
        Path current = directory.resolve(Scope.LAUNCH.fileName());
        Path previous = directory.resolve(Scope.LAUNCH.previousFileName());
        var other = Files.writeString(directory.resolve("other-data.txt"), "preserve");
        var store = new LocalPreparationDiagnostics(Optional.of(directory));
        try (var first = new PreparationDiagnostics(store)) {
            first.launch();
            var interrupted = Files.readString(current);
            try (var second = new PreparationDiagnostics(store)) {
                second.launch().finish(Status.COMPLETE);
            }
            assertTrue(Files.readString(current).contains("COMPLETE"));
            // Last in-progress snapshot can have advanced since the initial synchronous write.
            assertTrue(Files.readString(previous).contains("IN_PROGRESS"));
            assertTrue(interrupted.contains("IN_PROGRESS"));
            assertTrue(Files.size(previous) <= 16 * 1024);
            assertFalse(Files.readString(current).contains(directory.toString()));
        }
        assertTrue(Files.readString(current).contains("COMPLETE"));
        try (var locked = new LocalBatchStore(directory).open()) {
            locked.purge();
        }
        assertFalse(Files.exists(current));
        assertFalse(Files.exists(previous));
        assertEquals("preserve", Files.readString(other));
    }
}
