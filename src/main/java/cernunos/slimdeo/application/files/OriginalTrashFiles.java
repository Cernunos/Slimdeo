// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.files;

import java.io.IOException;
import java.io.Serial;
import java.nio.file.Path;

/** Moves a verified original to the system Trash so it can be restored. */
public interface OriginalTrashFiles {
    /**
     * Checks the source against its recorded SHA-256 and revalidates the output before handing
     * the original to the system Trash.
     */
    void moveToTrash(Path source, String sourceSha256, Verification verifyOutput)
            throws IOException, InterruptedException;

    @FunctionalInterface
    interface Verification {
        void verify() throws IOException, InterruptedException;
    }

    /** The system did not confirm a recoverable move to Trash. */
    final class TrashUnavailable extends IOException {
        @Serial
        private static final long serialVersionUID = 1L;

        public TrashUnavailable() {
            this(null);
        }

        public TrashUnavailable(Throwable cause) {
            super("A move to the system Trash could not be confirmed", cause);
        }
    }
}
