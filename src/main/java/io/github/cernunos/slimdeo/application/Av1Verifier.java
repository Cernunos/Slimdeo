// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import io.github.cernunos.slimdeo.domain.PublicationEvidence;

public interface Av1Verifier {
    Duration validateSource(Path source, Path workDirectory) throws IOException, InterruptedException;

    PublicationEvidence verify(Path source, Path candidate, Path workDirectory)
            throws IOException, InterruptedException;

    default Duration validateSource(Path source, Path workDirectory, AudioMode audioMode)
            throws IOException, InterruptedException {
        return validateSource(source, workDirectory);
    }

    default PublicationEvidence verify(Path source, Path candidate, Path workDirectory, AudioMode audioMode)
            throws IOException, InterruptedException {
        return verify(source, candidate, workDirectory);
    }
}
