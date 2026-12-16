// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspaceRecoveryTest {
    @TempDir
    Path files;

    @Test
    void preservesAnActiveWorkspaceThenCleansItsNamesWithoutTouchingTheSourceOrOutput() throws Exception {
        Path state = files.resolve("state");
        var workspace = new LocalConversionWorkspace(Optional.of(state));
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = files.resolve("result.mkv");
        Path staging;
        Path anchor;

        try (var stage = workspace.open(source, destination)) {
            staging = stage.directory();
            anchor = staging.resolveSibling(staging.getFileName() + ".owner");
            Path candidate = Files.writeString(staging.resolve("candidate.mkv"), "result");
            stage.publish(stage.fingerprintCandidate(candidate, ignored -> { }));
            workspace.recover();

            assertTrue(Files.isSameFile(candidate, destination));
            assertTrue(Files.exists(anchor));
        }

        assertFalse(Files.exists(staging));
        assertFalse(Files.exists(anchor));
        assertEquals("source", Files.readString(source));
        assertEquals("result", Files.readString(destination));
        try (var records = Files.list(state.resolve("workspaces"))) {
            assertEquals(0, records.filter(path -> path.getFileName().toString().startsWith("workspace-")).count());
        }
    }

    @Test
    void leavesAnUnidentifiedNativeCommandAndCollectsItOnceItsIdentityIsKnownToHaveStopped() throws Exception {
        var claim = abandonedWorkspace();
        var work = new WorkspaceRecovery(files.resolve("state"));
        Path child = Files.writeString(claim.directory().resolve(".media-command"), "starting\n");
        Path candidate = Files.writeString(claim.directory().resolve("candidate.mkv"), "in progress");

        work.recover();
        assertEquals("in progress", Files.readString(candidate));

        Files.writeString(child, "starting\nnot a pid");
        work.recover();
        assertEquals("in progress", Files.readString(candidate));

        Files.writeString(child, "starting\n" + WorkspaceRecovery.Worker.current(ProcessHandle.current()).encode());
        work.recover();
        assertEquals("in progress", Files.readString(candidate));

        Files.writeString(child, "starting\n" + claim.worker().encode());
        work.recover();
        assertFalse(Files.exists(claim.directory()));
        assertFalse(Files.exists(claim.anchor()));
    }

    @Test
    void preservesAnUnrelatedWorkspaceAndAReplacementWithACopiedMarker() throws Exception {
        var claim = abandonedWorkspace();
        Path renamed = Files.move(claim.directory(), files.resolve("renamed"));
        Files.createDirectory(claim.directory());
        Files.copy(renamed.resolve(claim.marker().getFileName()), claim.marker());
        Path replacement = Files.writeString(claim.directory().resolve("original.mkv"), "keep this");
        Path similar = Files.createDirectory(files.resolve(".slimdeo-31415"));
        Path unrelated = Files.writeString(similar.resolve("video.mkv"), "other video");

        new WorkspaceRecovery(files.resolve("state")).recover();

        assertEquals("keep this", Files.readString(replacement));
        assertEquals("other video", Files.readString(unrelated));
        assertTrue(Files.exists(renamed));
        assertTrue(Files.exists(claim.anchor()));
    }

    @Test
    void keepsConversionAvailableWhenTheOptionalRegistryCannotBeOpened() throws Exception {
        Path state = Files.createDirectory(files.resolve("state"));
        Path foreignRegistry = Files.writeString(state.resolve("workspaces"), "keep this");
        var workspace = new LocalConversionWorkspace(Optional.of(state));
        Path source = Files.writeString(files.resolve("source.mkv"), "source");
        Path destination = files.resolve("result.mkv");
        Path staging;

        workspace.recover();
        try (var stage = workspace.open(source, destination)) {
            staging = stage.directory();
            Path candidate = Files.writeString(staging.resolve("candidate.mkv"), "result");
            stage.publish(stage.fingerprintCandidate(candidate, ignored -> { }));
        }

        assertFalse(Files.exists(staging));
        assertEquals("keep this", Files.readString(foreignRegistry));
        assertEquals("source", Files.readString(source));
        assertEquals("result", Files.readString(destination));
    }

    @Test
    void erasesRegistryRecordsWithoutTouchingTheRecordedWorkspaceOrUnrelatedLocalState() throws Exception {
        var claim = abandonedWorkspace();
        Path state = files.resolve("state");
        Path unrelated = Files.writeString(state.resolve("workspaces/other.properties"), "keep this");

        var recovery = new WorkspaceRecovery(state);
        recovery.forget();
        recovery.recover();

        assertFalse(Files.exists(state.resolve("workspaces").resolve(claim.recordName())));
        assertEquals("keep this", Files.readString(unrelated));
        assertTrue(Files.exists(claim.marker()));
        assertTrue(Files.exists(claim.anchor()));
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void recoversAnAbandonedWorkspaceWithoutFollowingADirectoryLink() throws Exception {
        var claim = abandonedWorkspace();
        Path outside = Files.createDirectory(files.resolve("outside"));
        Path original = Files.writeString(outside.resolve("original.mkv"), "original");
        Files.createSymbolicLink(claim.directory().resolve("alias"), outside);

        new WorkspaceRecovery(files.resolve("state")).recover();

        assertFalse(Files.exists(claim.directory()));
        assertEquals("original", Files.readString(original));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void skipsAWorkspaceContainingADirectoryJunction() throws Exception {
        var claim = abandonedWorkspace();
        Path outside = Files.createDirectory(files.resolve("outside"));
        Path original = Files.writeString(outside.resolve("original.mkv"), "original");
        Path junction = claim.directory().resolve("junction");
        var create = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", junction.toString(), outside.toString())
                .redirectErrorStream(true).start();
        assertEquals(0, create.waitFor(), () -> new String(readOutput(create)));
        try {
            new WorkspaceRecovery(files.resolve("state")).recover();
            assertEquals("original", Files.readString(original));
            assertTrue(Files.exists(junction));
        } finally {
            Files.delete(junction);
        }
    }

    private static byte[] readOutput(Process process) {
        try (var output = process.getInputStream()) {
            return output.readAllBytes();
        } catch (java.io.IOException unavailable) {
            return new byte[0];
        }
    }

    private WorkspaceRecovery.Claim abandonedWorkspace() throws Exception {
        Path staging = Files.createDirectory(files.resolve(".slimdeo-56789")).toRealPath();
        var previousOwner = departedWorker();
        var claim = new WorkspaceRecovery.Claim(staging, UUID.randomUUID(), WorkspaceRecovery.DirectoryStamp.read(staging),
                WorkspaceRecovery.DirectoryStamp.read(staging.getParent()), previousOwner);
        Files.writeString(claim.marker(), claim.token().toString());
        Files.createLink(claim.anchor(), claim.marker());
        try (var state = LocalStateFiles.open(files.resolve("state/workspaces"))) {
            state.replace(claim.recordName(), claim.properties(), 8192);
        }
        return claim;
    }

    private static WorkspaceRecovery.Worker departedWorker() throws Exception {
        String program = java.io.File.separatorChar == '\\' ? "java.exe" : "java";
        Path java = Path.of(System.getProperty("java.home"), "bin", program);
        var process = new ProcessBuilder(java.toString(), "-version")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        try {
            assertTrue(process.waitFor(10, TimeUnit.SECONDS));
            return WorkspaceRecovery.Worker.current(process.toHandle());
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }
}
