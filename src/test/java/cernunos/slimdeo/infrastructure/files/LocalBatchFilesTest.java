// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.batch.PublishedOutputs;
import cernunos.slimdeo.application.collections.FolderCollection;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.files.BatchFiles.OutputStatus;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.application.files.BatchFiles.ScanIssue;
import cernunos.slimdeo.application.files.BatchFiles.ScanProgress;
import cernunos.slimdeo.domain.batch.BatchPlan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LocalBatchFilesTest {
    @Test
    void measuresTheSameIndependentDigestWithoutAnExtraRead(@TempDir Path temp) throws Exception {
        Path source = Files.writeString(temp.resolve("source.bin"), "abc");
        var files = new LocalBatchFiles();
        var updates = new ArrayList<cernunos.slimdeo.application.files.ReadProgress>();
        String hash = files.sha256(source, updates::add);
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hash);
        assertEquals(0, updates.getFirst().bytesRead());
        assertEquals(3, updates.getLast().bytesRead());
        assertEquals(3, updates.getLast().expectedBytes());
        assertEquals(1.0, updates.getLast().fraction().orElseThrow());
        assertEquals("abc", Files.readString(source));
    }

    @Test
    void interruptsAnIndependentDigestAtTheFirstObservation(@TempDir Path temp) throws Exception {
        Path source = Files.writeString(temp.resolve("source.bin"), "abc");
        try {
            assertThrows(InterruptedException.class,
                    () -> new LocalBatchFiles().sha256(source, read -> Thread.currentThread().interrupt()));
        } finally {
            Thread.interrupted();
        }
        assertEquals("abc", Files.readString(source));
    }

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
    void scansSelectedDirectoryBeforeItsDescendantsInBothModes() throws Exception {
        Path archive = directory.resolve("branches.zip");
        // ZipFS lists these sibling directories before the root video.
        try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            for (String name : List.of("racine.MP4", "branche/", "branche/étage/", "branche/étage/enfant.MOV",
                    "sorties/", "sorties/ancienne-conversion.mkv")) {
                zip.putNextEntry(new ZipEntry(name));
                zip.closeEntry();
            }
        }
        try (var tree = FileSystems.newFileSystem(archive)) {
            Path root = tree.getPath("/");
            Path input = root.resolve("racine.MP4");
            Path child = root.resolve("branche/étage/enfant.MOV");
            Path output = root.resolve("sorties");
            for (boolean recursive : List.of(false, true)) {
                var inspected = new ArrayList<Path>();
                var scan = files.scan(root, recursive, Set.of(output), ignored -> {}, source -> {
                    inspected.add(source);
                    return BatchFiles.hasVideoExtension(source);
                });

                assertEquals(recursive ? List.of(input, child) : List.of(input), inspected);
                assertEquals(recursive ? List.of(child, input) : List.of(input), scan.sources());
                assertEquals(recursive ? List.of(new ScanIssue(output, ScanIssue.Reason.OUTPUT_DIRECTORY))
                        : List.of(), scan.issues());
            }
        }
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
    void rediscoversFoldersOnEveryCollectionOpenAndPreservesOrdinaryDuplicateRows() throws Exception {
        Path top = Files.createDirectory(directory.resolve("rushs"));
        Path nested = Files.createDirectory(top.resolve("jour 2"));
        Path subject = Files.createFile(top.resolve("1 entrée.mp4"));
        Path child = Files.createFile(nested.resolve("autre.mkv"));
        Path deleted = Files.createDirectory(directory.resolve("retiré"));
        Path removed = Files.createFile(deleted.resolve("disparaît.mkv"));
        Path later = directory.resolve("absent");
        Path swapped = Files.createDirectory(directory.resolve("remplaçable"));
        Path beforeSwap = Files.createFile(swapped.resolve("avant.mkv"));
        var saved = collections().create("Vacances", List.of(top, nested, nested.resolve(".."), deleted, later, swapped),
                true, false);
        assertEquals(List.of(top, nested, deleted, later, swapped), saved.folders());

        var first = previewCollection(collections().list().getFirst());
        assertEquals(List.of(subject, child, child, removed, beforeSwap),
                first.plan().entries().stream().map(entry -> entry.source()).toList());
        assertEquals(Optional.of(BatchPlan.Problem.DUPLICATE_SOURCE), first.plan().entries().get(2).problem());
        assertEquals(List.of(new ScanIssue(later, ScanIssue.Reason.UNAVAILABLE)), first.issues());

        Files.move(deleted, directory.resolve("dossier déplacé"));
        Path arrived = Files.createFile(Files.createDirectory(later).resolve("présent.mkv"));
        Files.move(swapped, directory.resolve("ancienne copie"));
        Path afterSwap = Files.createFile(Files.createDirectory(swapped).resolve("après.mkv"));
        var second = previewCollection(collections().list().getFirst());

        assertEquals(List.of(subject, child, child, arrived, afterSwap),
                second.plan().entries().stream().map(entry -> entry.source()).toList());
        assertEquals(Optional.of(BatchPlan.Problem.DUPLICATE_SOURCE), second.plan().entries().get(2).problem());
        assertEquals(List.of(new ScanIssue(deleted, ScanIssue.Reason.UNAVAILABLE)), second.issues());
        assertEquals(List.of(top, nested, deleted, later, swapped), collections().list().getFirst().folders());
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

            collections().create("Voyages", List.of(directory.resolve("voyages")), true, false);
            var opened = previewCollection(collections().list().getFirst());
            assertEquals(List.of(source), opened.plan().entries().stream().map(entry -> entry.source()).toList());
            assertEquals(List.of(new ScanIssue(inaccessible, ScanIssue.Reason.UNAVAILABLE)), opened.issues());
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

        var progress = new java.util.ArrayList<cernunos.slimdeo.application.files.ReadProgress>();
        assertEquals(PublishedOutputStatus.MATCHES,
                files.inspectPublishedOutput(directory, output, fingerprint, expectedBytes, progress::add));
        assertEquals(0, progress.getFirst().bytesRead());
        assertEquals(expectedBytes, progress.getLast().bytesRead());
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
        var direct = files.sourceIdentity(reference).orElseThrow();
        assertEquals(Optional.of(fingerprint), files.sourceFingerprint(reference, direct));
        assertTrue(files.sourceIdentity(output).isEmpty());
        var throughParentLink = files.sourceIdentity(redirectedOutput).orElseThrow();
        assertTrue(files.sourceFingerprint(redirectedOutput, throughParentLink).isEmpty());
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

        collections().create("Avec un lien", List.of(link, target), true, false);
        var opened = previewCollection(collections().list().getFirst());
        assertEquals(List.of(target.resolve("source.mkv")),
                opened.plan().entries().stream().map(entry -> entry.source()).toList());
        assertEquals(List.of(new ScanIssue(link, ScanIssue.Reason.REDIRECTED)), opened.issues());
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

            collections().create("Avec une jonction", List.of(sourceDirectory, junction), true, false);
            var opened = previewCollection(collections().list().getFirst());
            assertTrue(opened.plan().entries().isEmpty());
            assertTrue(opened.issues().contains(new ScanIssue(junction, ScanIssue.Reason.REDIRECTED)));
        } finally {
            if (command.isAlive()) {
                command.destroyForcibly();
            }
            Files.deleteIfExists(junction);
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void recognizesTheCanonicalPublicationAcrossWindowsShortAndCanonicalFolderNames() throws Exception {
        Path abbreviated = Files.createDirectory(directory.resolve("Vidéo caméra"));
        Path canonical = abbreviated.toRealPath();
        assumeTrue(!abbreviated.equals(canonical), "The test directory has no Windows short alias");
        Path source = Files.writeString(abbreviated.resolve("sortie-av1.mkv"), "previously verified output");
        Path recorded = source.toRealPath();
        var proof = new PublishedOutputs.Proof(recorded, Files.size(source), files.sha256(source));
        collections().create("Alias Windows", List.of(abbreviated, canonical), true, false);
        var request = new BatchRequest(List.of(), collections().list().getFirst().imports(), Optional.empty(),
                false, "-av1");
        var planner = new PlanAv1Batch(files, ignored -> fail("Unexpected probe"), paths -> {
            assertEquals(Set.of(source, recorded), paths);
            return new PublishedOutputs.Snapshot(List.of(proof), false);
        });

        var opened = planner.plan(request, ignored -> { });

        assertTrue(opened.issues().isEmpty());
        assertEquals(2, opened.plan().entries().size());
        assertEquals(1, opened.plan().readyCount());
        assertEquals(recorded, opened.plan().entries().getFirst().sourceIdentity().orElseThrow().canonicalPath());
        assertEquals(Set.of(source, recorded), opened.verifiedOutputs());
        assertEquals(Optional.of(BatchPlan.Problem.DUPLICATE_SOURCE), opened.plan().entries().getLast().problem());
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

    private LocalFolderCollections collections() {
        return new LocalFolderCollections(Optional.of(directory.resolve("collection-state")));
    }

    private PlanAv1Batch.ImportResult previewCollection(FolderCollection opened) throws InterruptedException {
        var request = new BatchRequest(List.of(), opened.imports(), Optional.empty(), false, "-av1")
                .withContentSearch(opened.contentSearch());
        return new PlanAv1Batch(files).plan(request, ignored -> { });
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
