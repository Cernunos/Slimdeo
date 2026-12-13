// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.File;
import java.nio.channels.ClosedByInterruptException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import io.github.cernunos.slimdeo.application.BatchStoreException;
import io.github.cernunos.slimdeo.application.FolderCollectionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LocalFolderCollectionsTest {
    @TempDir
    Path directory;

    @Test
    void persistsOnlyDefinitionsAndKeepsOrderAndIdentityAcrossChanges() throws Exception {
        var storage = collections();
        assertTrue(storage.list().isEmpty());
        Path first = directory.resolve("Vidéos été");
        Path disconnected = directory.resolve("Disque absent").resolve("Rushes");
        var archives = storage.create("Soirées #1", List.of(first, disconnected), true, true);
        var projects = storage.create("Projets", List.of(disconnected), false, false);

        var reopened = collections();
        assertEquals(List.of(archives, projects), reopened.list());
        var renamed = reopened.rename(archives.id(), "Vidéothèque = été");
        assertEquals(archives.withName("Vidéothèque = été"), renamed);
        assertEquals(List.of(renamed, projects), collections().list());
        reopened.remove(archives.id());

        assertEquals(List.of(projects), collections().list());
        assertFalse(Files.exists(first));
        assertFalse(Files.exists(disconnected));
    }

    @Test
    void refusesDuplicateNamesAndStaleIdentifiersWithoutWriting() throws Exception {
        var store = collections();
        var paths = List.of(directory.resolve("sources"));
        store.create("Été", paths, true, false);
        var second = store.create("Hiver", paths, false, false);
        var original = Files.readAllBytes(definitions());
        var missing = UUID.randomUUID();

        assertEquals(FolderCollectionException.Reason.DUPLICATE_NAME,
                assertThrows(FolderCollectionException.class, () -> store.create("E\u0301TÉ", paths, false, true)).reason());
        assertEquals(FolderCollectionException.Reason.DUPLICATE_NAME,
                assertThrows(FolderCollectionException.class, () -> store.rename(second.id(), "été")).reason());
        assertEquals(FolderCollectionException.Reason.MISSING,
                assertThrows(FolderCollectionException.class, () -> store.rename(missing, "Absent")).reason());
        assertEquals(FolderCollectionException.Reason.MISSING,
                assertThrows(FolderCollectionException.class, () -> store.remove(missing)).reason());
        assertArrayEquals(original, Files.readAllBytes(definitions()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"schema=2\ncount=0\n", "schema=1\ncount=1\ncollection.0.name=Incomplète\n",
            "schema=1\ncount=-1\n", "schema=1\ncount=0\nunknown=value\n"})
    void leavesUnreadableDefinitionsUntouchedByEveryOperation(String malformed) throws Exception {
        var store = collections();
        var original = store.create("Archive", List.of(directory.resolve("médias")), true, true);
        Files.writeString(definitions(), malformed);

        assertEquals(BatchStoreException.Reason.CORRUPT, assertThrows(BatchStoreException.class, store::list).reason());
        assertEquals(BatchStoreException.Reason.CORRUPT, assertThrows(BatchStoreException.class,
                () -> store.create("Ajout", original.folders(), false, false)).reason());
        assertEquals(BatchStoreException.Reason.CORRUPT, assertThrows(BatchStoreException.class,
                () -> store.rename(original.id(), "Renommée")).reason());
        assertEquals(BatchStoreException.Reason.CORRUPT, assertThrows(BatchStoreException.class,
                () -> store.remove(original.id())).reason());
        assertEquals(malformed, Files.readString(definitions()));
    }

    @Test
    void keepsTheLastCompleteDefinitionAfterAnAbandonedOrFailedWrite() throws Exception {
        var store = collections();
        var saved = store.create("Archive", List.of(directory.resolve("médias")), true, true);
        var original = Files.readAllBytes(definitions());
        Path temporary = state().resolve(".state-write.tmp");
        Files.writeString(temporary, "schema=1\ncount=1\n");

        assertEquals(List.of(saved), collections().list());
        Files.delete(temporary);
        Files.createDirectory(temporary);
        assertEquals(BatchStoreException.Reason.WRITE_FAILED, assertThrows(BatchStoreException.class,
                () -> store.rename(saved.id(), "Demandée")).reason());
        assertArrayEquals(original, Files.readAllBytes(definitions()));

        Files.delete(temporary);
        var renamed = store.rename(saved.id(), "Demandée");
        assertEquals(List.of(renamed), collections().list());
        assertFalse(Files.exists(temporary));
    }

    @Test
    void channelInterruptionBeforePublicationPreservesTheLastCompleteDefinition() throws Exception {
        var saved = collections().create("Archive", List.of(directory.resolve("médias")), true, true);
        var original = Files.readAllBytes(definitions());
        // Hold the real lock first so the interrupt occurs during the temporary write.
        String fileName = definitions().getFileName().toString();
        try (var files = LocalStateFiles.open(state())) {
            var attempted = files.read(fileName, 4_096).orElseThrow();
            attempted.setProperty("collection.0.name", "Interrompue");
            Thread.currentThread().interrupt();
            try {
                assertThrows(ClosedByInterruptException.class, () -> files.replace(fileName, attempted, 4_096));
            } finally {
                Thread.interrupted();
            }
        }

        assertArrayEquals(original, Files.readAllBytes(definitions()));
        assertFalse(Files.exists(state().resolve(".state-write.tmp")));
        assertEquals(List.of(saved), collections().list());
    }

    @Test
    void aFreshJvmReadsTheSameDefinitionAfterTheWriterHasClosed() throws Exception {
        var definition = collections().create("Été", List.of(directory.resolve("Vidéos")), false, true);
        String javaName = File.separatorChar == '\\' ? "java.exe" : "java";
        Path java = Path.of(System.getProperty("java.home"), "bin", javaName);
        Path app = Path.of(LocalFolderCollections.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path tests = Path.of(Reopen.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var process = new ProcessBuilder(java.toString(), "-cp", app + File.pathSeparator + tests,
                Reopen.class.getName(), state().toString()).redirectErrorStream(true).start();
        try {
            assertTrue(process.waitFor(15, TimeUnit.SECONDS), "The reader JVM did not exit");
            var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            assertEquals(0, process.exitValue(), output);
            assertEquals(definition.id() + "|" + definition.name() + "|false|true|" + definition.folders().getFirst(),
                    output);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    public static final class Reopen {
        public static void main(String[] args) throws Exception {
            var store = new LocalFolderCollections(Optional.of(Path.of(args[0])));
            var definition = store.list().getFirst();
            System.out.write((definition.id() + "|" + definition.name() + "|" + definition.recursive() + "|"
                    + definition.contentSearch() + "|" + definition.folders().getFirst()).getBytes(StandardCharsets.UTF_8));
        }
    }

    @Test
    void sharesTheBatchLockAndPurgesOnlyLocalState() throws Exception {
        Path sourceFolder = Files.createDirectory(directory.resolve("source"));
        Path source = Files.writeString(sourceFolder.resolve("média.avi"), "source");
        Path destination = Files.writeString(directory.resolve("existant.mkv"), "destination");
        Path unrelated = directory.resolve("unrelated.properties");
        var store = collections();
        var saved = store.create("Archives", List.of(sourceFolder), true, true);
        Files.writeString(unrelated, "unrelated");
        try (var batch = new LocalBatchStore(state()).open()) {
            assertEquals(BatchStoreException.Reason.IN_USE, assertThrows(BatchStoreException.class, store::list).reason());
            assertEquals(BatchStoreException.Reason.IN_USE, assertThrows(BatchStoreException.class,
                    () -> store.remove(saved.id())).reason());
            batch.purge();
        }

        assertFalse(Files.exists(definitions()));
        assertTrue(store.list().isEmpty());
        assertEquals("source", Files.readString(source));
        assertEquals("destination", Files.readString(destination));
        assertEquals("unrelated", Files.readString(unrelated));
    }

    @Test
    void createsAPrivateStateDirectoryOnPosix() throws Exception {
        assumeTrue(directory.getFileSystem().supportedFileAttributeViews().contains("posix"));

        collections().create("Privée", List.of(directory.resolve("médias")), true, true);

        assertEquals(PosixFilePermissions.fromString("rwx------"), Files.getPosixFilePermissions(state()));
    }

    private LocalFolderCollections collections() {
        return new LocalFolderCollections(Optional.of(state()));
    }

    private Path state() {
        return directory.resolve("state");
    }

    private Path definitions() {
        return state().resolve("collections.properties");
    }
}
