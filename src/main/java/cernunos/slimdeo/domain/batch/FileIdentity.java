// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.domain.batch;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

/** The observed identity of a file at the time its conversion is planned. */
public record FileIdentity(Path canonicalPath, Optional<String> fileKey, long sizeBytes,
                           Instant lastModifiedAt, Instant createdAt) {
}
