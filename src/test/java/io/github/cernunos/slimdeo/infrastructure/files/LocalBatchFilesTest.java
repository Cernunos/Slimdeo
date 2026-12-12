// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import io.github.cernunos.slimdeo.application.BatchFiles.OutputStatus;
import io.github.cernunos.slimdeo.application.BatchFiles.PublishedOutputStatus;
import io.github.cernunos.slimdeo.application.BatchFiles.ScanIssue;
import io.github.cernunos.slimdeo.application.BatchFiles.ScanProgress;
import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.application.ConversionPreflightException;
import io.github.cernunos.slimdeo.application.ConversionPreflightException.Reason;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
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

        var scan = files.scan(directory, true, Set.of(output.getParent()), ignored -> {});
        assertEquals(List.of(input), scan.sources());
        assertEquals(List.of(new ScanIssue(staging, ScanIssue.Reason.WORK_DIRECTORY),
                        new ScanIssue(output.getParent(), ScanIssue.Reason.OUTPUT_DIRECTORY)),
                scan.issues().stream().sorted(Comparator.comparing(issue -> issue.path().toString())).toList());
        assertEquals(List.of(output.resolve("résultat.mkv"), input), files.scan(directory, true, Optional.of(directory)));
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void retainsDeepReadableBranchesWhenADescendantIsUnreadable() throws Exception {
        Path readable = Files.createDirectories(directory.resolve("voyages/jour 2/caméra"));
        Path source = Files.createFile(readable.resolve("île.MOV"));
        Path inaccessible = Files.createDirectory(directory.resolve("voyages/privé"));
        Path ignored = Files.createFile(inaccessible.resolve("autre.mkv"));
        var permissions = Files.getPosixFilePermissions(inaccessible);
        try {
            Files.setPosixFilePermissions(inaccessible, PosixFilePermissions.fromString("---------"));
            assumeTrue(!Files.isReadable(inaccessible), "The test account can bypass directory permissions");

            var scan = files.scan(directory, true, Set.of(), progress -> {});

            assertEquals(List.of(source), scan.sources());
            assertEquals(List.of(new ScanIssue(inaccessible, ScanIssue.Reason.UNAVAILABLE)), scan.issues());

            var planner = new PlanAv1Batch(files);
            var request = new BatchRequest(List.of(), List.of(new BatchRequest.Folder(directory, true)),
                    Optional.empty(), false, "-av1");
            var initial = planner.plan(request, ignoredProgress -> { });
            var reuse = planner.plan(request, Optional.of(initial.inventory()), progress -> fail("Unexpected scan"));
            assertEquals(initial.issues(), reuse.issues());
            assertEquals(initial.plan(), reuse.plan());
        } finally {
            Files.setPosixFilePermissions(inaccessible, permissions);
        }
        assertTrue(Files.exists(ignored));
    }

    @Test
    void reportsCumulativeCountsAndCanBeCancelledFromAProgressUpdate() throws Exception {
        for (int index = 0; index < 130; index++) {
            Files.createFile(directory.resolve("note-" + index + ".txt"));
        }
        Path video = Files.createFile(directory.resolve("vidéo.mp4"));
        var updates = new ArrayList<ScanProgress>();
        var scan = files.scan(directory, true, Set.of(), updates::add);

        assertEquals(List.of(video), scan.sources());
        assertEquals(new ScanProgress(1, 0, 0), updates.getFirst());
        assertEquals(new ScanProgress(1, 131, 1), updates.getLast());
        assertTrue(updates.size() > 2);

        assertThrows(InterruptedException.class, () -> files.scan(directory, true, Set.of(),
                progress -> Thread.currentThread().interrupt()));
        assertFalse(Thread.currentThread().isInterrupted());
        assertTrue(Files.exists(video));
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
    void distinguishesAMissingPublicationFromChangedAndEquivalentBytes() throws Exception {
        Path output = Files.writeString(directory.resolve("publiée.mkv"), "content-A");
        Path original = Files.copy(output, directory.resolve("original.mkv"));
        long expectedBytes = Files.size(output);
        String fingerprint = files.sha256(output);

        assertEquals(PublishedOutputStatus.MATCHES,
                files.inspectPublishedOutput(directory, output, fingerprint, expectedBytes));
        Files.delete(output);
        assertEquals(PublishedOutputStatus.MISSING,
                files.inspectPublishedOutput(directory, output, fingerprint, expectedBytes));
        Files.copy(original, output);
        assertEquals(PublishedOutputStatus.MATCHES,
                files.inspectPublishedOutput(directory, output, fingerprint, expectedBytes));
        Files.writeString(output, "content-B");
        assertEquals(PublishedOutputStatus.REPLACED,
                files.inspectPublishedOutput(directory, output, fingerprint, expectedBytes));
        assertEquals("content-B", Files.readString(output));
        assertEquals("content-A", Files.readString(original));
        Files.delete(output);
        Files.createDirectory(output);
        assertEquals(PublishedOutputStatus.REPLACED,
                files.inspectPublishedOutput(directory, output, fingerprint, expectedBytes));
        assertTrue(Files.isDirectory(output));
    }

    @Test
    void checksMissingParentsWithoutCreatingThemAndDistinguishesAnUnavailableRoot() throws Exception {
        Path root = Files.createDirectory(directory.resolve("sorties"));
        Path parent = root.resolve("jour 1");
        Path output = parent.resolve("vidéo.mkv");
        Path reference = Files.writeString(directory.resolve("reference.mkv"), "reference");
        long expectedBytes = Files.size(reference);
        String fingerprint = files.sha256(reference);

        assertEquals(PublishedOutputStatus.MISSING,
                files.inspectPublishedOutput(root, output, fingerprint, expectedBytes));
        assertFalse(Files.exists(parent));
        assertEquals(PublishedOutputStatus.UNAVAILABLE,
                files.inspectPublishedOutput(parent, output, fingerprint, expectedBytes));
        assertEquals(PublishedOutputStatus.UNAVAILABLE,
                files.inspectPublishedOutput(root, reference, fingerprint, expectedBytes));
        assertEquals("reference", Files.readString(reference));
    }

    @Test
    void doesNotTrustLinksEvenWhenTheirTargetHasTheVerifiedBytes() throws Exception {
        Path root = Files.createDirectory(directory.resolve("sorties"));
        Path other = Files.createDirectory(directory.resolve("autre"));
        Path reference = Files.writeString(other.resolve("vidéo.mkv"), "reference");
        Path output = root.resolve("vidéo.mkv");
        Path redirected = root.resolve("jour 1");
        Path redirectedOutput = redirected.resolve(output.getFileName());
        createSymbolicLink(output, reference);
        createSymbolicLink(redirected, other);
        long expectedBytes = Files.size(reference);
        String fingerprint = files.sha256(reference);

        assertEquals(PublishedOutputStatus.REPLACED,
                files.inspectPublishedOutput(root, output, fingerprint, expectedBytes));
        assertEquals(PublishedOutputStatus.UNAVAILABLE,
                files.inspectPublishedOutput(root, redirectedOutput, fingerprint, expectedBytes));
        assertTrue(Files.isSymbolicLink(output));
        assertTrue(Files.isSymbolicLink(redirected));
        assertEquals("reference", Files.readString(reference));
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void reportsAnUnreadablePublicationAsUnavailable() throws Exception {
        Path output = Files.writeString(directory.resolve("vidéo.mkv"), "reference");
        long expectedBytes = Files.size(output);
        String fingerprint = files.sha256(output);
        var permissions = Files.getPosixFilePermissions(output);
        try {
            Files.setPosixFilePermissions(output, PosixFilePermissions.fromString("---------"));
            assumeTrue(!Files.isReadable(output), "The test account can bypass file permissions");
            assertEquals(PublishedOutputStatus.UNAVAILABLE,
                    files.inspectPublishedOutput(directory, output, fingerprint, expectedBytes));
        } finally {
            Files.setPosixFilePermissions(output, permissions);
        }
        assertEquals("reference", Files.readString(output));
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
        Path video = Files.writeString(externalDirectory.resolve("source.mkv"), "reference");
        Path junction = sourceDirectory.resolve("junction");
        var command = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", junction.toString(),
                externalDirectory.toString()).redirectErrorStream(true).start();
        try {
            assertTrue(command.waitFor(10, TimeUnit.SECONDS));
            assumeTrue(command.exitValue() == 0, "Directory junctions are unavailable on this volume");
            assertFalse(files.isImportDirectory(junction));
            assertEquals(List.of(), files.scan(sourceDirectory, true, Optional.empty()));
            var planner = new PlanAv1Batch(files);
            var folders = List.of(new BatchRequest.Folder(sourceDirectory, true));
            var initial = planner.plan(new BatchRequest(List.of(), folders, Optional.empty(), false, "-av1"),
                    ignored -> { });
            var withJunctionOutput = new BatchRequest(List.of(), folders, Optional.of(junction), false, "-av1");
            var reused = planner.plan(withJunctionOutput, Optional.of(initial.inventory()), progress -> fail("Unexpected scan"));
            assertSame(initial.inventory(), reused.inventory());
            assertTrue(reused.plan().entries().isEmpty());
            assertUnavailable(sourceDirectory, junction.resolve("new folder").resolve("output.mkv"));
            assertEquals(PublishedOutputStatus.UNAVAILABLE,
                    files.inspectPublishedOutput(sourceDirectory, junction.resolve(video.getFileName()),
                            files.sha256(video), Files.size(video)));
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
            Path reference = Files.writeString(directory.resolve("reference.mkv"), "reference");
            String fingerprint = files.sha256(reference);
            Thread.currentThread().interrupt();
            assertThrows(InterruptedException.class,
                    () -> files.inspectPublishedOutput(directory, reference, fingerprint, 9));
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
