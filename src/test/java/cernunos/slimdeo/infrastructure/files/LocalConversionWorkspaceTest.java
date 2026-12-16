// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LocalConversionWorkspaceTest {
    @TempDir
    Path files;

    private final LocalConversionWorkspace workspace = new LocalConversionWorkspace();

    @Test
    void publishesOnlyTheCompletedCandidateAndCleansUp() throws Exception {
        Path source = Files.writeString(files.resolve("video original.mkv"), "source");
        Path destination = files.resolve("video allégée.mkv");
        Path stage;

        try (var staging = workspace.open(source, destination)) {
            stage = staging.directory();
            assertEquals(files.toRealPath(), stage.getParent());
            try (var entries = Files.list(stage)) {
                assertEquals(0, entries.count());
            }
            Path candidate = Files.writeString(stage.resolve("candidate.mkv"), "result");
            assertFalse(Files.exists(destination));

            staging.checkSource();
            staging.publish(staging.fingerprintCandidate(candidate, ignored -> { }));

            assertTrue(Files.isSameFile(candidate, destination));
        }

        assertEquals("source", Files.readString(source));
        assertEquals("result", Files.readString(destination));
        assertFalse(Files.exists(stage));
    }

    @Test
    void reportsTheExistingSourceHashAndRecheckWithoutChangingTheDigest() throws Exception {
        byte[] content = new byte[3 * 128 * 1024 + 17];
        Path source = Files.write(files.resolve("source.mkv"), content);
        Path destination = files.resolve("new.mkv");
        var initial = new ArrayList<ReadProgress>();
        var recheck = new ArrayList<ReadProgress>();
        try (var staging = workspace.open(source, destination, initial::add)) {
            assertEquals(WorkspaceSource.sha256OfRegularFile(source), staging.sourceSha256().orElseThrow());
            staging.checkSource(recheck::add);
            assertEquals(0, initial.getFirst().bytesRead());
            assertEquals(content.length, initial.getLast().bytesRead());
            assertEquals(content.length, initial.getLast().expectedBytes());
            assertEquals(0, recheck.getFirst().bytesRead());
            assertEquals(content.length, recheck.getLast().bytesRead());
            assertFalse(Files.exists(destination));
        }
        assertEquals(content.length, Files.size(source));
    }

    @Test
    void workspaceIdentityIsTheCapturedSourceObservationNotALaterPathLookup() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = files.resolve("new.mkv");
        var localFiles = new LocalBatchFiles();
        var approved = localFiles.sourceIdentity(source).orElseThrow();
        try (var staging = workspace.open(source, destination)) {
            assertEquals(approved, staging.observedSourceIdentity().orElseThrow());
            Path original = Files.move(source, files.resolve("held-source.mkv"));
            Files.writeString(source, "external replacement");
            assertFalse(localFiles.sourceIdentity(source).equals(staging.observedSourceIdentity()));
            assertEquals(approved, staging.observedSourceIdentity().orElseThrow());
            assertEquals(Reason.SOURCE_CHANGED,
                    assertThrows(ConversionPreflightException.class, staging::checkSourceIdentity).reason());
            assertEquals("source", Files.readString(original));
        }
        assertEquals("external replacement", Files.readString(source));
        assertFalse(Files.exists(destination));
    }

    @Test
    void completionOfReadDoesNotCertifyAChangedSource() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = files.resolve("new.mkv");
        assertThrows(IOException.class, () -> workspace.open(source, destination, read -> {
            if (read.bytesRead() == read.expectedBytes()) {
                try {
                    Files.writeString(source, "changed source");
                } catch (IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
            }
        }));
        assertEquals("changed source", Files.readString(source));
        assertFalse(Files.exists(destination));
        try (var entries = Files.list(files)) {
            assertEquals(List.of(source), entries.toList());
        }
    }

    @Test
    void interruptionAtTheStartOfAReadCleansThePrivateWorkspace() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = files.resolve("new.mkv");
        assertThrows(InterruptedException.class,
                () -> workspace.open(source, destination, read -> Thread.currentThread().interrupt()));
        assertFalse(Thread.currentThread().isInterrupted());
        assertEquals("source", Files.readString(source));
        try (var entries = Files.list(files)) {
            assertEquals(List.of(source), entries.toList());
        }
    }

    @Test
    void analyzesInPrivateScratchSpaceAndKeepsTheMediaDirectoryUnchanged() throws Exception {
        Path source = Files.writeString(files.resolve("vidéo originale.mkv"), "source");
        Path destination = Files.writeString(files.resolve("vidéo originale-av1.mkv"), "existing output");
        Path stage;

        try (var staging = workspace.openAnalysis(source)) {
            stage = staging.directory();
            assertFalse(stage.toRealPath().startsWith(files.toRealPath()));
            assertTrue(staging.sourceSha256().isEmpty());
            assertEquals(OptionalLong.of(0), staging.temporaryBytes());
            Path excerpts = Files.createDirectory(stage.resolve("excerpts"));
            Files.write(excerpts.resolve("reference.mkv"), new byte[7]);
            Path report = Files.write(stage.resolve("report.xml"), new byte[3]);
            assertEquals(OptionalLong.of(10), staging.temporaryBytes());
            Files.delete(report);
            assertEquals(OptionalLong.of(7), staging.temporaryBytes());
            staging.checkSourceIdentity();
            staging.checkSource();
        }

        assertFalse(Files.exists(stage));
        assertEquals("source", Files.readString(source));
        assertEquals("existing output", Files.readString(destination));
        try (var entries = Files.list(files)) {
            assertEquals(List.of(destination, source), entries.sorted().toList());
        }
    }

    @Test
    void rejectsASourceChangedAfterAnalysisBegan() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "original");
        Files.setLastModifiedTime(source, FileTime.from(Instant.parse("2026-01-01T00:00:00Z")));

        try (var staging = workspace.openAnalysis(source)) {
            Files.writeString(source, "different size");
            assertEquals(Reason.SOURCE_CHANGED,
                    assertThrows(ConversionPreflightException.class, staging::checkSourceIdentity).reason());

            Files.writeString(source, "modified");
            Files.setLastModifiedTime(source, FileTime.from(Instant.parse("2026-01-02T00:00:00Z")));
            assertEquals(Reason.SOURCE_CHANGED,
                    assertThrows(ConversionPreflightException.class, staging::checkSource).reason());
        }
    }

    @Test
    void rejectsASourceReplacedAfterAnalysisBegan() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "original");
        Path replacement = Files.writeString(files.resolve("replacement.mkv"), "another");

        try (var staging = workspace.openAnalysis(source)) {
            Files.move(replacement, source, StandardCopyOption.REPLACE_EXISTING);
            assertEquals(Reason.SOURCE_CHANGED,
                    assertThrows(ConversionPreflightException.class, staging::checkSource).reason());
        }
    }

    @Test
    void conversionStillRejectsAContentChangeAtTheSameSizeAndModifiedTime() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "original");
        Path destination = files.resolve("output.mkv");
        var modificationTime = Files.getLastModifiedTime(source);

        try (var staging = workspace.open(source, destination)) {
            assertEquals(WorkspaceSource.sha256OfRegularFile(source), staging.sourceSha256().orElseThrow());
            Files.writeString(source, "modified");
            Files.setLastModifiedTime(source, modificationTime);
            staging.checkSourceIdentity();
            assertEquals(Reason.SOURCE_CHANGED,
                    assertThrows(ConversionPreflightException.class, staging::checkSource).reason());
        }

        assertEquals("modified", Files.readString(source));
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void measuresAndCleansScratchWithoutFollowingDirectoryLinks() throws Exception {
        Path outside = Files.createDirectory(files.resolve("outside"));
        Path source = Files.writeString(outside.resolve("source.mkv"), "source");
        Path stage;

        try (var staging = workspace.openAnalysis(source)) {
            stage = staging.directory();
            Files.createSymbolicLink(stage.resolve("redirection"), outside);
            Files.write(stage.resolve("report.txt"), new byte[3]);
            assertEquals(OptionalLong.of(3), staging.temporaryBytes());
        }

        assertFalse(Files.exists(stage));
        assertEquals("source", Files.readString(source));
    }

    @Test
    void rejectsAnExistingDestinationAndTheSourceItself() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = Files.writeString(files.resolve("destination.mkv"), "already here");

        assertThrows(FileAlreadyExistsException.class, () -> workspace.open(source, destination));
        assertThrows(FileAlreadyExistsException.class, () -> workspace.open(source, source));
        assertEquals("already here", Files.readString(destination));
        assertEquals("source", Files.readString(source));
        try (var entries = Files.list(files)) {
            assertEquals(2, entries.count());
        }
    }

    @Test
    void rejectsMissingOrNonDirectoryDestinationParents() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path missingParent = files.resolve("missing");

        assertEquals(Reason.DESTINATION_UNAVAILABLE, assertThrows(ConversionPreflightException.class,
                () -> workspace.open(source, missingParent.resolve("output.mkv"))).reason());
        assertEquals(Reason.DESTINATION_UNAVAILABLE, assertThrows(ConversionPreflightException.class,
                () -> workspace.open(source, source.resolve("output.mkv"))).reason());
        assertFalse(Files.exists(missingParent));
        assertEquals("source", Files.readString(source));
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void refusesPublicationIfTheApprovedFolderBecomesARedirection() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path approved = Files.createDirectory(files.resolve("approved"));
        Path destination = approved.resolve("destination.mkv");
        Path elsewhere = files.resolve("elsewhere");

        try (var staging = workspace.open(source, destination)) {
            Path candidate = Files.writeString(staging.directory().resolve("candidate.mkv"), "result");
            var proof = staging.fingerprintCandidate(candidate, ignored -> { });
            Files.move(approved, elsewhere);
            Files.createSymbolicLink(approved, elsewhere);
            try {
                var failure = assertThrows(ConversionPreflightException.class, () -> staging.publish(proof));
                assertEquals(Reason.DESTINATION_UNAVAILABLE, failure.reason());
                assertFalse(Files.exists(elsewhere.resolve(destination.getFileName())));
            } finally {
                Files.delete(approved);
                Files.move(elsewhere, approved);
            }
        }

        assertEquals("source", Files.readString(source));
        assertFalse(Files.exists(destination));
    }

    @Test
    void checksForExhaustedSpaceWithoutEstimatingTheOutputSize() {
        assertEquals(Reason.INSUFFICIENT_SPACE, assertThrows(ConversionPreflightException.class,
                () -> LocalConversionWorkspace.requireUsableSpace(0)).reason());
        assertDoesNotThrow(() -> LocalConversionWorkspace.requireUsableSpace(1));
    }

    @Test
    void rejectsAFileSystemWithoutHardLinksBeforeOpeningTheSource() throws Exception {
        Path missingSource = files.resolve("source.mkv");
        Path archive = files.resolve("destination.zip");

        try (var zip = FileSystems.newFileSystem(archive, Map.of("create", "true"))) {
            Path root = zip.getPath("/");
            Path destination = root.resolve("output.mkv");

            assertEquals(Reason.PUBLICATION_UNSUPPORTED, assertThrows(ConversionPreflightException.class,
                    () -> workspace.open(missingSource, destination)).reason());
            try (var entries = Files.list(root)) {
                assertEquals(0, entries.count());
            }
        }
    }

    @Test
    void cleansUpStagingWhenTheSourceCannotBeOpened() throws Exception {
        Path missingSource = files.resolve("source.mkv");
        Path destination = files.resolve("output.mkv");

        assertThrows(NoSuchFileException.class, () -> workspace.open(missingSource, destination));
        try (var entries = Files.list(files)) {
            assertEquals(0, entries.count());
        }
    }

    @Test
    void preservesADestinationCreatedWhileConversionWasRunning() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = files.resolve("destination.mkv");
        Path stage;

        try (var staging = workspace.open(source, destination)) {
            stage = staging.directory();
            Path candidate = Files.writeString(stage.resolve("candidate.mkv"), "result");
            var proof = staging.fingerprintCandidate(candidate, ignored -> { });
            Files.writeString(destination, "concurrent output");
            assertThrows(FileAlreadyExistsException.class, () -> staging.publish(proof));
        }

        assertEquals("concurrent output", Files.readString(destination));
        assertEquals("source", Files.readString(source));
        assertFalse(Files.exists(stage));
    }

    @Test
    void refusesToLinkAReplacementOfTheFingerprintedCandidate() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = files.resolve("destination.mkv");

        try (var staging = workspace.open(source, destination)) {
            Path candidate = Files.writeString(staging.directory().resolve("candidate.mkv"), "result");
            var proof = staging.fingerprintCandidate(candidate, ignored -> { });
            Path held = Files.move(candidate, staging.directory().resolve("held.mkv"));
            Files.writeString(candidate, "different output");

            assertThrows(IOException.class, () -> staging.publish(proof));
            assertEquals("result", Files.readString(held));
            assertEquals("different output", Files.readString(candidate));
        }

        assertEquals("source", Files.readString(source));
        assertFalse(Files.exists(destination));
    }

    @Test
    void detectsChangedSourceBytesEvenWhenSizeAndLastModifiedTimeAreRestored() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "before");
        Path destination = files.resolve("destination.mkv");
        var modificationTime = Files.getLastModifiedTime(source);

        try (var staging = workspace.open(source, destination)) {
            Files.writeString(source, "edited");
            Files.setLastModifiedTime(source, modificationTime);
            assertThrows(IOException.class, staging::checkSource);
        }

        assertEquals("edited", Files.readString(source));
        assertFalse(Files.exists(destination));
    }

    @Test
    void rejectsAnUnownedCandidateAndHardLinksToTheSource() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = files.resolve("destination.mkv");
        Path unrelated = Files.writeString(files.resolve("unrelated.mkv"), "unrelated");

        try (var staging = workspace.open(source, destination)) {
            Path alias = Files.createLink(staging.directory().resolve("alias.mkv"), source);
            assertThrows(IOException.class, () -> staging.fingerprintCandidate(unrelated, ignored -> { }));
            assertThrows(IOException.class, () -> staging.fingerprintCandidate(alias, ignored -> { }));
            assertThrows(IOException.class, () -> staging.discard(unrelated));
            assertThrows(IOException.class, () -> staging.discard(alias));
        }

        assertFalse(Files.exists(destination));
        assertEquals("source", Files.readString(source));
        assertEquals("unrelated", Files.readString(unrelated));
    }

    @Test
    void discardsRejectedCandidatesBeforeTheNextAttempt() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = files.resolve("destination.mkv");

        try (var staging = workspace.open(source, destination)) {
            Path candidate = Files.writeString(staging.directory().resolve("candidate.mkv"), "rejected attempt");
            staging.discard(candidate);
            assertFalse(Files.exists(candidate));
            assertFalse(Files.exists(destination));

            Files.writeString(candidate, "next attempt");
            staging.checkSource();
            staging.publish(staging.fingerprintCandidate(candidate, ignored -> { }));
        }

        assertEquals("next attempt", Files.readString(destination));
        assertEquals("source", Files.readString(source));
    }

    @Test
    void treatsDanglingDestinationLinksAsOccupiedAndDoesNotFollowStageLinksOnCleanup() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path dangling = files.resolve("dangling.mkv");
        try {
            Files.createSymbolicLink(dangling, files.resolve("missing.mkv"));
        } catch (IOException | UnsupportedOperationException unavailable) {
            assumeTrue(false, "Symbolic links unavailable on this test system");
        }
        assertThrows(FileAlreadyExistsException.class, () -> workspace.open(source, dangling));

        Path destination = files.resolve("destination.mkv");
        try (var staging = workspace.open(source, destination)) {
            Path candidate = Files.createSymbolicLink(staging.directory().resolve("candidate.mkv"), source);
            assertThrows(IOException.class, () -> staging.fingerprintCandidate(candidate, ignored -> { }));
        }

        assertTrue(Files.exists(dangling, LinkOption.NOFOLLOW_LINKS));
        assertFalse(Files.exists(destination));
        assertEquals("source", Files.readString(source));
    }

    @Test
    void anInterruptedSourceCheckLeavesTheExistingFilesUntouched() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = files.resolve("destination.mkv");

        try (var staging = workspace.open(source, destination)) {
            Thread.currentThread().interrupt();
            try {
                assertThrows(InterruptedException.class, staging::checkSource);
            } finally {
                Thread.interrupted();
            }
        }

        assertEquals("source", Files.readString(source));
        assertFalse(Files.exists(destination));
    }

    @Test
    void doesNotPublishWhenInterruptionArrivesAfterTheSourceCheck() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = files.resolve("destination.mkv");

        try (var staging = workspace.open(source, destination)) {
            Path candidate = Files.writeString(staging.directory().resolve("candidate.mkv"), "result");
            staging.checkSource();
            var proof = staging.fingerprintCandidate(candidate, ignored -> { });
            Thread.currentThread().interrupt();
            try {
                assertThrows(InterruptedIOException.class, () -> staging.publish(proof));
            } finally {
                Thread.interrupted();
            }
        }

        assertEquals("source", Files.readString(source));
        assertFalse(Files.exists(destination));
    }

    @Test
    void doesNotCleanUpAReplacementForTheStagingDirectory() throws Exception {
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = files.resolve("destination.mkv");

        var staging = workspace.open(source, destination);
        Path replacement = staging.directory();
        Files.move(replacement, files.resolve("renamed-stage"));
        Files.createDirectory(replacement);
        Path unrelated = Files.writeString(replacement.resolve("unrelated.txt"), "keep this");

        assertEquals(OptionalLong.empty(), staging.temporaryBytes());
        assertThrows(IOException.class, staging::close);
        assertEquals("keep this", Files.readString(unrelated));
        assertEquals("source", Files.readString(source));
    }
}
