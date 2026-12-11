// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import io.github.cernunos.slimdeo.application.BatchFiles.FileIdentity;

/** An immutable snapshot of the rows presented to the user before starting a batch. */
public record BatchPlan(List<Entry> entries) {
    public BatchPlan {
        entries = List.copyOf(entries);
    }

    public long readyCount() {
        return entries.stream().filter(Entry::ready).count();
    }

    public enum Problem {
        SOURCE_UNAVAILABLE, DUPLICATE_SOURCE, INVALID_SUFFIX, INVALID_DESTINATION_NAME, DESTINATION_UNAVAILABLE,
        DESTINATION_EXISTS, DUPLICATE_DESTINATION, DESTINATION_OVERLAP, INVALID_NAME_TEMPLATE
    }

    public record Entry(Path source, Optional<FileIdentity> sourceIdentity, Optional<Path> outputRoot,
                        Optional<Path> destination, Optional<Problem> problem) {
        public Entry {
            if (problem.isEmpty() && (sourceIdentity.isEmpty() || outputRoot.isEmpty() || destination.isEmpty())) {
                throw new IllegalArgumentException("A ready row requires a source identity and a destination");
            }
        }

        public boolean ready() {
            return problem.isEmpty();
        }

        Entry withProblem(Problem problem) {
            return new Entry(source, sourceIdentity, outputRoot, destination, Optional.of(problem));
        }
    }
}
