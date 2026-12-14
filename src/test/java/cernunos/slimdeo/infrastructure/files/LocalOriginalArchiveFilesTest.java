// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.files.OriginalArchiveFiles.RecoveryRequired;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalOriginalArchiveFilesTest {
    @TempDir
    Path directory;

    private final LocalOriginalArchiveFiles files = new LocalOriginalArchiveFiles();

    @Test
    void verifiesTheCopyWhileTheSourceStillExistsAndPreservesCollidingNames() throws Exception {
        Path first = createSource("first", "Premier clip");
        Path second = createSource("second", "Deuxième clip");
        Path firstLocation = first.toRealPath();
        Path parent = Files.createDirectory(directory.resolve("archives"));
        Path archive = files.createArchive(parent);
        String firstProof = WorkspaceSource.sha256OfRegularFile(first);
        String secondProof = WorkspaceSource.sha256OfRegularFile(second);
        var firstChecks = new AtomicInteger();
        var secondChecks = new AtomicInteger();

        Path firstCopy = files.move(archive, first, firstProof, () -> {
            assertEquals(firstChecks.getAndIncrement() == 0, Files.exists(first));
            try (var entries = Files.walk(archive)) {
                var existing = entries.filter(path -> path.getFileName().equals(first.getFileName())).findFirst().orElseThrow();
                assertEquals(firstProof, WorkspaceSource.sha256OfRegularFile(existing));
            }
        });
        Path secondCopy = files.move(archive, second, secondProof,
                () -> assertEquals(secondChecks.getAndIncrement() == 0, Files.exists(second)));

        assertEquals(2, firstChecks.get());
        assertEquals(2, secondChecks.get());
        assertEquals(first.getFileName(), firstCopy.getFileName());
        assertEquals(second.getFileName(), secondCopy.getFileName());
        assertFalse(Files.exists(first));
        assertFalse(Files.exists(second));
        assertNotEquals(firstCopy, secondCopy);
        assertEquals(firstProof, WorkspaceSource.sha256OfRegularFile(firstCopy));
        assertEquals(secondProof, WorkspaceSource.sha256OfRegularFile(secondCopy));

        var properties = new Properties();
        Path receipt = firstCopy.getParent().getParent().resolve("original.properties");
        try (var input = Files.newInputStream(receipt)) {
            properties.load(input);
        }
        assertEquals(firstLocation, Path.of(properties.getProperty("source")));
        assertEquals(firstCopy, Path.of(properties.getProperty("archive")));
        assertEquals(firstProof, properties.getProperty("sha256"));
        assertFalse(Files.exists(Path.of(properties.getProperty("holding"))));
    }

    @Test
    void retainsTheSourceIfThePublishedMkvNoLongerPassesVerification() throws Exception {
        Path source = createSource("source", "original vidéo");
        Path archive = files.createArchive(directory);
        String proof = WorkspaceSource.sha256OfRegularFile(source);

        assertThrows(IOException.class, () -> files.move(archive, source, proof, () -> {
            throw new IOException("The published MKV changed during the copy");
        }));

        assertEquals(proof, WorkspaceSource.sha256OfRegularFile(source));
        try (var entries = Files.list(archive)) {
            assertEquals(0, entries.count());
        }
    }

    @Test
    void propagatesCancellationBeforeClaimingTheSource() throws Exception {
        Path source = createSource("source", "original vidéo");
        Path archive = files.createArchive(directory);
        String proof = WorkspaceSource.sha256OfRegularFile(source);

        assertThrows(InterruptedException.class, () -> files.move(archive, source, proof, () -> {
            throw new InterruptedException("Canceled before relocating the source");
        }));

        assertEquals(proof, WorkspaceSource.sha256OfRegularFile(source));
    }

    @Test
    void restoresTheSourceIfTheFinalMkvRecheckFailsAfterTheClaim() throws Exception {
        Path source = createSource("source", "original vidéo");
        Path archive = files.createArchive(directory);
        String proof = WorkspaceSource.sha256OfRegularFile(source);
        var checks = new AtomicInteger();

        assertThrows(IOException.class, () -> files.move(archive, source, proof, () -> {
            if (checks.incrementAndGet() == 2) {
                assertFalse(Files.exists(source));
                throw new IOException("The published MKV disappeared after the atomically claimed source was verified");
            }
        }));

        assertEquals(2, checks.get());
        assertEquals(proof, WorkspaceSource.sha256OfRegularFile(source));
    }

    @Test
    void restoresTheSourceAndPropagatesCancellationAfterTheClaim() throws Exception {
        Path source = createSource("source", "original vidéo");
        Path archive = files.createArchive(directory);
        String proof = WorkspaceSource.sha256OfRegularFile(source);

        assertThrows(InterruptedException.class, () -> files.move(archive, source, proof, () -> {
            if (Files.notExists(source)) {
                Thread.currentThread().interrupt();
                throw new InterruptedException("Canceled after claiming the source");
            }
        }));

        assertEquals(proof, WorkspaceSource.sha256OfRegularFile(source));
    }

    @Test
    void leavesARecoverableReceiptInsteadOfOverwritingAReplacementSource() throws Exception {
        Path source = createSource("source", "original vidéo");
        Path archive = files.createArchive(directory);
        String proof = WorkspaceSource.sha256OfRegularFile(source);

        var failure = assertThrows(RecoveryRequired.class, () -> files.move(archive, source, proof, () -> {
            if (Files.notExists(source)) {
                Files.writeString(source, "autre fichier");
                throw new IOException("Output disappeared");
            }
        }));

        assertEquals("autre fichier", Files.readString(source));
        var properties = new Properties();
        try (var input = Files.newInputStream(failure.receipt())) {
            properties.load(input);
        }
        assertEquals(proof, WorkspaceSource.sha256OfRegularFile(Path.of(properties.getProperty("holding"))));
        assertEquals(proof, WorkspaceSource.sha256OfRegularFile(Path.of(properties.getProperty("archive"))));
    }

    @Test
    void discardsThePartialArchiveWhenItDoesNotMatchTheOriginalProof() throws Exception {
        Path source = createSource("source", "original vidéo");
        Path archive = files.createArchive(directory);

        assertThrows(IOException.class, () -> files.move(archive, source, "0".repeat(64), () -> { }));

        assertEquals("original vidéo", Files.readString(source));
        try (var entries = Files.list(archive)) {
            assertEquals(0, entries.count());
        }
    }

    @Test
    void verifiesTheClaimedSourceEvenAfterItsRecordedAttributesWereRestored() throws Exception {
        Path source = createSource("source", "1234");
        Path archive = files.createArchive(directory);
        String proof = WorkspaceSource.sha256OfRegularFile(source);
        var time = Files.getLastModifiedTime(source);

        assertThrows(IOException.class, () -> files.move(archive, source, proof, () -> {
            Files.writeString(source, "5678");
            Files.setLastModifiedTime(source, time);
        }));

        assertEquals("5678", Files.readString(source));
    }

    @Test
    void checksTheArchiveAgainBeforeDeletingTheHeldOriginal() throws Exception {
        Path source = createSource("source", "1234");
        Path archive = files.createArchive(directory);
        String proof = WorkspaceSource.sha256OfRegularFile(source);

        assertThrows(IOException.class, () -> files.move(archive, source, proof, () -> {
            try (var entries = Files.walk(archive)) {
                Path copy = entries.filter(path -> path.getFileName().equals(source.getFileName())).findFirst().orElseThrow();
                var time = Files.getLastModifiedTime(copy);
                Files.writeString(copy, "5678");
                Files.setLastModifiedTime(copy, time);
            }
        }));

        assertEquals("1234", Files.readString(source));
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void refusesToMoveLinksAndRefusesARedirectedArchiveDirectory() throws Exception {
        Path source = createSource("source", "original vidéo");
        Path archive = files.createArchive(directory);
        Path linkedArchive = Files.createSymbolicLink(directory.resolve("autre-archive"), archive);
        Path linkedSource = Files.createSymbolicLink(directory.resolve("autre-clip.mp4"), source);
        String proof = WorkspaceSource.sha256OfRegularFile(source);

        assertThrows(IOException.class, () -> files.createArchive(linkedArchive));
        assertThrows(IOException.class, () -> files.move(linkedArchive, source, proof, () -> { }));
        assertThrows(IOException.class, () -> files.move(archive, linkedSource, proof, () -> { }));

        assertTrue(Files.isSymbolicLink(linkedSource));
        assertEquals(proof, WorkspaceSource.sha256OfRegularFile(source));
    }

    private Path createSource(String parent, String contents) throws IOException {
        return Files.writeString(Files.createDirectory(directory.resolve(parent)).resolve("vidéo.mp4"), contents);
    }
}
