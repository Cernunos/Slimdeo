// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.util.Objects;
import java.util.OptionalDouble;
import cernunos.slimdeo.application.files.BatchFiles.ScanProgress;

/** Real discovery observations; filesystem traversal has no known denominator. */
public sealed interface DiscoveryProgress {
    long units();

    OptionalDouble fraction();

    record Scan(ScanProgress counts) implements DiscoveryProgress {
        public Scan {
            Objects.requireNonNull(counts);
        }

        @Override
        public long units() {
            return counts.directoriesVisited() + counts.filesVisited() + counts.videosFound();
        }

        @Override
        public OptionalDouble fraction() {
            return OptionalDouble.empty();
        }
    }

    /** Completed input occurrences in one known, bounded processing stage, not the entire import. */
    record Count(long completed, long total) implements DiscoveryProgress {
        public Count {
            if (completed < 0 || total < completed) {
                throw new IllegalArgumentException("Invalid discovery count");
            }
        }

        @Override
        public long units() {
            return completed;
        }

        @Override
        public OptionalDouble fraction() {
            return total > 0 ? OptionalDouble.of((double) completed / total) : OptionalDouble.empty();
        }
    }
}
