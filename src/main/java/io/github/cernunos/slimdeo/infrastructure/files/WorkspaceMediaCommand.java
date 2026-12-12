// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Prevents recovery while a media command might still use a registered workspace. */
public final class WorkspaceMediaCommand implements AutoCloseable {
    private static final String NAME = ".media-command";
    private static final String STARTING = "starting\n";

    private final WorkspaceRecovery.Claim claim;
    private Process child;

    private WorkspaceMediaCommand(WorkspaceRecovery.Claim claim) {
        this.claim = claim;
    }

    public static WorkspaceMediaCommand open(Path workingDirectory) throws IOException {
        var claim = WorkspaceRecovery.activeFor(workingDirectory).orElse(null);
        if (claim != null) {
            claim.requireOwned();
            WorkspaceRecovery.DirectoryStamp.read(workingDirectory.toAbsolutePath().normalize());
            Path marker = marker(claim.directory());
            try (var channel = FileChannel.open(marker, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS)) {
                WorkspaceRecovery.write(channel, STARTING);
            }
        }
        return new WorkspaceMediaCommand(claim);
    }

    public void started(Process process) throws IOException {
        child = process;
        if (claim != null) {
            claim.requireOwned();
            try (var channel = FileChannel.open(marker(claim.directory()), StandardOpenOption.APPEND,
                    LinkOption.NOFOLLOW_LINKS)) {
                WorkspaceRecovery.write(channel, WorkspaceRecovery.Worker.current(process.toHandle()).encode());
            }
        }
    }

    @Override
    public void close() throws IOException {
        if (claim != null && (child == null || !child.isAlive())) {
            claim.requireOwned();
            Files.delete(marker(claim.directory()));
        }
    }

    static boolean mayStillBeRunning(Path directory) throws IOException {
        Path marker = marker(directory);
        String content;
        try {
            if (!WorkspaceRecovery.attributes(marker).isRegularFile()) {
                return true;
            }
            try (var input = Files.newInputStream(marker, LinkOption.NOFOLLOW_LINKS)) {
                content = new String(input.readNBytes(129), StandardCharsets.UTF_8);
            }
        } catch (NoSuchFileException noCommand) {
            return false;
        }
        if (!content.startsWith(STARTING) || content.length() > 128) {
            return true;
        }
        try {
            return !WorkspaceRecovery.Worker.parse(content.substring(STARTING.length())).definitelyStopped();
        } catch (IllegalArgumentException unclear) {
            // A process could have launched immediately before the Java process was interrupted.
            return true;
        }
    }

    private static Path marker(Path directory) {
        return directory.resolve(NAME);
    }
}
