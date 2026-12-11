// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import io.github.cernunos.slimdeo.application.BatchFiles.OutputStatus;
import io.github.cernunos.slimdeo.application.ConversionPreflightException;
import io.github.cernunos.slimdeo.application.ConversionPreflightException.Reason;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LocalBatchFilesTest {
    @TempDir
    Path directory;

    private final LocalBatchFiles files = new LocalBatchFiles();

    @Test
    void importsKnownExtensionsInStableOrderAndOnlyRecursesOnRequest() throws Exception {
        Path topA = Files.createFile(directory.resolve("A.MP4"));
        Path topB = Files.createFile(directory.resolve("B film.mov"));
        Path nested = Files.createDirectories(directory.resolve("jour 2"));
        Path child = Files.createFile(nested.resolve("entrée.WEBM"));
        Files.createFile(directory.resolve("notes.txt"));
        Files.createDirectory(directory.resolve("nom-de-dossier.mkv"));

        assertEquals(List.of(topA, topB), files.scan(directory, false, Optional.empty()));
        assertEquals(List.of(topA, topB, child), files.scan(directory, true, Optional.empty()));
        assertTrue(files.isImportDirectory(nested));
        assertFalse(files.isImportDirectory(child));
    }

    @Test
    void excludesTheNestedOutputAndStagingDirectories() throws Exception {
        Path input = Files.createFile(directory.resolve("vidéo.mkv"));
        Path output = Files.createDirectories(directory.resolve("sorties/sous-dossier"));
        Files.createFile(output.resolve("résultat.mkv"));
        Path staging = Files.createDirectory(directory.resolve(".slimdeo-abc"));
        Files.createFile(staging.resolve("candidate-38.mkv"));

        assertEquals(List.of(input), files.scan(directory, true, Optional.of(output.getParent().toRealPath())));
        assertEquals(List.of(output.resolve("résultat.mkv"), input), files.scan(directory, true, Optional.of(directory)));
    }

    @Test
    void recordsIdentityAndMetadataForAnExplicitlySelectedFile() throws Exception {
        Path source = Files.writeString(directory.resolve("media.unknown"), "source");
        var first = files.sourceIdentity(source).orElseThrow();

        assertEquals(source.toRealPath(), first.canonicalPath());
        assertEquals(6, first.sizeBytes());
        Files.writeString(source, "changed size");
        assertNotEquals(first, files.sourceIdentity(source).orElseThrow());
        assertTrue(files.sourceIdentity(directory).isEmpty());
        assertTrue(files.sourceIdentity(directory.resolve("absent")).isEmpty());
    }

    @Test
    void previewsMissingAncestorsWithoutCreatingThemAndPreparesOnlyTheApprovedPath() throws Exception {
        Path destination = directory.resolve("vacances").resolve("jour 1").resolve("plage-av1.mkv");

        assertEquals(OutputStatus.AVAILABLE, files.inspectOutput(directory, destination));
        assertFalse(Files.exists(directory.resolve("vacances")));

        files.prepareOutput(directory, destination);
        assertTrue(Files.isDirectory(destination.getParent()));
        assertFalse(Files.exists(destination));
        files.prepareOutput(directory, destination);
        assertFalse(Files.exists(destination));
    }

    @Test
    void leavesAnExistingDestinationUntouched() throws Exception {
        Path destination = Files.writeString(directory.resolve("déjà présent.mkv"), "do not replace");

        assertEquals(OutputStatus.EXISTS, files.inspectOutput(directory, destination));
        assertThrows(FileAlreadyExistsException.class, () -> files.prepareOutput(directory, destination));
        assertEquals("do not replace", Files.readString(destination));
    }

    @Test
    void refusesMissingRootsParentFilesAndEscapes() throws Exception {
        Path occupiedParent = Files.createFile(directory.resolve("regular-file"));
        Path missingRoot = directory.resolve("missing-root");
        Path escape = directory.resolve("..").resolve("outside.mkv");

        assertUnavailable(directory, occupiedParent.resolve("output.mkv"));
        assertUnavailable(missingRoot, missingRoot.resolve("output.mkv"));
        assertUnavailable(directory, escape);
        assertUnavailable(directory, directory);
        assertFalse(Files.exists(missingRoot));
    }

    @Test
    void omitsSymbolicSourcesAndRefusesRedirectedOutputFolders() throws Exception {
        Path target = Files.createDirectory(directory.resolve("target"));
        Files.createFile(target.resolve("source.mkv"));
        Path link = directory.resolve("alias");
        createSymbolicLink(link, target);
        createSymbolicLink(directory.resolve("aliased file.mkv"), target.resolve("source.mkv"));
        Path destination = link.resolve("new folder").resolve("output.mkv");

        assertFalse(files.isImportDirectory(link));
        assertTrue(files.sourceIdentity(directory.resolve("aliased file.mkv")).isEmpty());
        assertEquals(List.of(target.resolve("source.mkv")), files.scan(directory, true, Optional.empty()));
        assertUnavailable(directory, destination);
        assertUnavailable(link, destination);
        assertFalse(Files.exists(target.resolve("new folder")));
    }

    @Test
    void rejectsADanglingDestinationLinkAsAnOccupiedName() throws Exception {
        Path target = directory.resolve("missing.mkv");
        Path destination = directory.resolve("output.mkv");
        createSymbolicLink(destination, target);

        assertEquals(OutputStatus.EXISTS, files.inspectOutput(directory, destination));
        assertThrows(FileAlreadyExistsException.class, () -> files.prepareOutput(directory, destination));
        assertTrue(Files.isSymbolicLink(destination));
        assertFalse(Files.exists(target));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void refusesDirectoryJunctionsDuringBothDiscoveryAndPreparation() throws Exception {
        Path sourceDirectory = Files.createDirectory(directory.resolve("input"));
        Path externalDirectory = Files.createDirectory(directory.resolve("outside"));
        Files.createFile(externalDirectory.resolve("source.mkv"));
        Path junction = sourceDirectory.resolve("junction");
        var command = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", junction.toString(),
                externalDirectory.toString()).redirectErrorStream(true).start();
        try {
            assertTrue(command.waitFor(10, TimeUnit.SECONDS));
            assumeTrue(command.exitValue() == 0, "Directory junctions are unavailable on this volume");
            assertFalse(files.isImportDirectory(junction));
            assertEquals(List.of(), files.scan(sourceDirectory, true, Optional.empty()));
            assertUnavailable(sourceDirectory, junction.resolve("new folder").resolve("output.mkv"));
            assertFalse(Files.exists(externalDirectory.resolve("new folder")));
        } finally {
            if (command.isAlive()) {
                command.destroyForcibly();
            }
            Files.deleteIfExists(junction);
        }
    }

    @Test
    void observesCancellationBeforeScanningOrCreatingDirectories() throws Exception {
        try {
            Thread.currentThread().interrupt();
            assertThrows(InterruptedException.class, () -> files.scan(directory, true, Optional.empty()));
            Thread.currentThread().interrupt();
            Path folder = directory.resolve("should-not-exist");
            assertThrows(InterruptedException.class, () -> files.prepareOutput(directory, folder.resolve("output.mkv")));
            assertFalse(Files.exists(folder));
        } finally {
            Thread.interrupted();
        }
    }

    private void assertUnavailable(Path root, Path destination) {
        assertEquals(OutputStatus.UNAVAILABLE, files.inspectOutput(root, destination));
        var failure = assertThrows(ConversionPreflightException.class, () -> files.prepareOutput(root, destination));
        assertEquals(Reason.DESTINATION_UNAVAILABLE, failure.reason());
    }

    private static void createSymbolicLink(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException | SecurityException unavailable) {
            assumeTrue(false, "Symbolic links are unavailable on this volume");
        }
    }
}
