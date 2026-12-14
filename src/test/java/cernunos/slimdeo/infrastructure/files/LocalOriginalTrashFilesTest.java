// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.files.OriginalTrashFiles.TrashUnavailable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalOriginalTrashFilesTest {
    @TempDir
    Path directory;

    @Test
    void handsOffOnlyAfterBothProofsMatch() throws Exception {
        var source = original();
        var trash = directory.resolve("fake-trash");
        var outputChecked = new AtomicBoolean();
        var files = new LocalOriginalTrashFiles((verified, check) -> {
            assertEquals(source.toRealPath(), verified);
            assertFalse(outputChecked.get());
            check.verify();
            assertTrue(outputChecked.get());
            Files.move(verified, trash);
        });

        files.moveToTrash(source, WorkspaceSource.sha256OfRegularFile(source), () -> outputChecked.set(true));

        assertFalse(Files.exists(source));
        assertEquals("original bytes", Files.readString(trash));
    }

    @Test
    void changedSourceDoesNotReachTheNativeOperation() throws Exception {
        var source = original();
        var recorded = WorkspaceSource.sha256OfRegularFile(source);
        Files.writeString(source, "new contents");
        var files = new LocalOriginalTrashFiles((verified, check) -> {
            throw new AssertionError("Mismatching original reached the Trash");
        });

        var failure = assertThrows(ConversionPreflightException.class,
                () -> files.moveToTrash(source, recorded, () -> { }));

        assertEquals(Reason.SOURCE_CHANGED, failure.reason());
        assertEquals("new contents", Files.readString(source));
    }

    @Test
    void anOutputChangedDuringTheOperationLeavesTheOriginalInPlace() throws Exception {
        var source = original();
        var error = new IOException("Output changed");
        var files = new LocalOriginalTrashFiles((verified, check) -> {
            check.verify();
            throw new AssertionError("Original approved without output");
        });

        assertSame(error, assertThrows(IOException.class, () ->
                files.moveToTrash(source, WorkspaceSource.sha256OfRegularFile(source), () -> {
                    throw error;
                })));

        assertEquals("original bytes", Files.readString(source));
    }

    @Test
    void sourceIdentityIsRecheckedAfterVerifyingOutput() throws Exception {
        var source = original();
        var files = new LocalOriginalTrashFiles((verified, check) -> {
            check.verify();
            throw new AssertionError("Changed original approved for Trash");
        });

        var failure = assertThrows(ConversionPreflightException.class, () ->
                files.moveToTrash(source, WorkspaceSource.sha256OfRegularFile(source),
                        () -> Files.writeString(source, "replacement")));

        assertEquals(Reason.SOURCE_CHANGED, failure.reason());
        assertEquals("replacement", Files.readString(source));
    }

    @Test
    void unavailableTrashDoesNotTriggerAnotherRemovalMethod() throws Exception {
        var source = original();
        var files = new LocalOriginalTrashFiles((verified, check) -> {
            check.verify();
            throw new TrashUnavailable();
        });

        assertThrows(TrashUnavailable.class, () ->
                files.moveToTrash(source, WorkspaceSource.sha256OfRegularFile(source), () -> { }));

        assertEquals("original bytes", Files.readString(source));
    }

    private Path original() throws IOException {
        return Files.writeString(directory.resolve("source.mp4"), "original bytes");
    }
}
