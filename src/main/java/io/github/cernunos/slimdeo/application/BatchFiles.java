// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** File discovery and destination checks for a conversion batch. */
public interface BatchFiles {
    List<String> VIDEO_EXTENSIONS = List.of("mkv", "mp4", "mov", "webm");

    record FileIdentity(Path canonicalPath, Optional<String> fileKey, long sizeBytes,
                        Instant lastModifiedAt, Instant createdAt) {
    }

    enum OutputStatus { AVAILABLE, EXISTS, UNAVAILABLE }

    enum PublishedOutputStatus { MATCHES, MISSING, REPLACED, UNAVAILABLE }

    List<Path> scan(Path directory, boolean recursive, Optional<Path> excludedOutputRoot)
            throws IOException, InterruptedException;

    boolean isImportDirectory(Path input) throws IOException;

    Optional<FileIdentity> sourceIdentity(Path source) throws IOException;

    /** Hashes a regular file without following a symbolic link. */
    String sha256(Path file) throws IOException, InterruptedException;

    /** Checks a proposed path without creating any files or directories. */
    OutputStatus inspectOutput(Path root, Path destination) throws IOException;

    /** Rechecks an approved destination against the verified content recorded for the row. */
    PublishedOutputStatus inspectPublishedOutput(Path root, Path destination, String expectedSha256, long expectedBytes)
            throws InterruptedException;

    /** Validates the approved path again and creates missing directories below its root. */
    void prepareOutput(Path root, Path destination) throws IOException, InterruptedException;
}
