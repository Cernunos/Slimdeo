// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

/** A forecast for the final file, independent of the publication decision. */
public sealed interface MkvSizeEstimate {
    record Range(long minimumBytes, long estimateBytes, long maximumBytes) implements MkvSizeEstimate {
        public Range {
            if (minimumBytes <= 0 || estimateBytes < minimumBytes || maximumBytes < estimateBytes) {
                throw new IllegalArgumentException("Expected a positive, ordered range");
            }
        }
    }

    enum Unavailable implements MkvSizeEstimate {
        OUTSIDE_PROFILE, SAMPLE_BELOW_TARGET, MEASUREMENT_UNAVAILABLE, UNQUALIFIED_FAMILY
    }
}
