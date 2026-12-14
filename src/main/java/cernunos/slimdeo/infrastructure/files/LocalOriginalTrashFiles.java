// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.files.OriginalTrashFiles;

/** Verifies the source and output immediately before recycling an original. */
public final class LocalOriginalTrashFiles implements OriginalTrashFiles {
    private final TrashOperation operation;

    public LocalOriginalTrashFiles() {
        this(platformOperation());
    }

    LocalOriginalTrashFiles(TrashOperation operation) {
        this.operation = Objects.requireNonNull(operation);
    }

    @Override
    public void moveToTrash(Path source, String sourceSha256, Verification verifyOutput)
            throws IOException, InterruptedException {
        Objects.requireNonNull(verifyOutput);
        if (sourceSha256 == null || !sourceSha256.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("The move to Trash requires the original SHA-256 proof");
        }
        var original = WorkspaceSource.inspect(source, true);
        if (original.sha256().filter(sourceSha256::equals).isEmpty()) {
            throw new ConversionPreflightException(Reason.SOURCE_CHANGED);
        }
        Thread requester = Thread.currentThread();
        operation.move(original.realPath(), () -> {
            checkInterrupted(requester);
            verifyOutput.verify();
            original.checkIdentity();
            checkInterrupted(requester);
        });
    }

    private static void checkInterrupted(Thread requester) throws InterruptedException {
        if (requester.isInterrupted()) {
            throw new InterruptedException("Move to Trash interrupted");
        }
    }

    private static TrashOperation platformOperation() {
        String platform = System.getProperty("os.name", "");
        if (platform.startsWith("Windows")) {
            return WindowsRecycleBin::move;
        }
        if (platform.equals("Linux")) {
            return LinuxTrash::move;
        }
        return (source, verify) -> {
            throw new TrashUnavailable();
        };
    }

    @FunctionalInterface
    interface TrashOperation {
        void move(Path source, Verification verify) throws IOException, InterruptedException;
    }
}
