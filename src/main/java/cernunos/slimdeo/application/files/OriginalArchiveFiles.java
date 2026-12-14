// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.files;

import java.io.IOException;
import java.io.Serial;
import java.nio.file.Path;

/** Relocates an original while preserving verified, recoverable bytes. */
public interface OriginalArchiveFiles {
    Path createArchive(Path parent) throws IOException;

    /** Checks the output again after the archive copy is verified and before removing the source. */
    Path move(Path archive, Path source, String sourceSha256, Verification verifyOutput)
            throws IOException, InterruptedException;

    @FunctionalInterface
    interface Verification {
        void verify() throws IOException, InterruptedException;
    }

    /** An interrupted relocation left its source safe in the location identified by the receipt. */
    final class RecoveryRequired extends IOException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final Path receipt;

        public RecoveryRequired(Path receipt, Throwable cause) {
            super("The original is safe in the location recorded in the archive receipt", cause);
            this.receipt = receipt;
        }

        public Path receipt() {
            return receipt;
        }
    }
}
