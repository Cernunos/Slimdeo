// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.io.Serial;
import java.nio.file.Path;

public final class BatchImportException extends IOException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final Path directory;

    public BatchImportException(Path directory, IOException cause) {
        super(directory.toString(), cause);
        this.directory = directory;
    }

    public Path directory() {
        return directory;
    }
}
