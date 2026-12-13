// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Path;
import java.util.Objects;

/** A bounded inspection of a single, local candidate. Full media verification belongs to conversion. */
@FunctionalInterface
public interface VideoContentProbe {
    enum Result { VIDEO, UNQUALIFIED, UNREADABLE, NOT_VIDEO, UNRECOGNIZED, INCONCLUSIVE, UNAVAILABLE, SOURCE_DOWNLOAD_REQUIRED }

    record Observation(Result result, boolean processStarted) {
        public Observation {
            Objects.requireNonNull(result);
        }
    }

    Observation probe(Path source) throws InterruptedException;
}
