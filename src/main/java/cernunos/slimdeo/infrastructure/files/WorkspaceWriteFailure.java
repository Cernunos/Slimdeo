// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Files;
import java.nio.file.Path;
import cernunos.slimdeo.application.conversion.ConversionFailure;

/** Classifies a failed write to an open workspace file before its space can be released. */
public final class WorkspaceWriteFailure {
    private WorkspaceWriteFailure() {
    }

    public static IOException classify(Path file, IOException failure) {
        if (failure instanceof ClosedByInterruptException) {
            return failure;
        }
        try {
            if (Files.getFileStore(file).getUsableSpace() == 0) {
                return ConversionFailure.fullWorkspace(failure);
            }
        } catch (IOException | SecurityException unavailable) {
            failure.addSuppressed(unavailable);
        }
        return failure;
    }
}
