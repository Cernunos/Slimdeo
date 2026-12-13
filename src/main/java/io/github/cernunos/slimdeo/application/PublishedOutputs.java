// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** Provides recorded publications for paths already found during discovery. */
@FunctionalInterface
public interface PublishedOutputs {
    Snapshot EMPTY = new Snapshot(List.of(), false);

    Snapshot proofs(Set<Path> candidatePaths) throws IOException, InterruptedException;

    record Snapshot(List<Proof> proofs, boolean partial) {
        public Snapshot {
            proofs = List.copyOf(proofs);
        }
    }

    record Proof(Path destination, long sizeBytes, String sha256) {
    }
}
