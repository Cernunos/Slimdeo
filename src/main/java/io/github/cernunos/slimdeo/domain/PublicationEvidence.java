// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Observations about a source and its assembled candidate, before any file is published. */
public record PublicationEvidence(long sourceBytes, long candidateBytes, Optional<VmafMeasurement> measurement,
                                  Map<MediaCheck, CheckResult> mediaChecks, Optional<String> outputAudioCodec) {
    public PublicationEvidence(long sourceBytes, long candidateBytes, Optional<VmafMeasurement> measurement,
                               Map<MediaCheck, CheckResult> mediaChecks) {
        this(sourceBytes, candidateBytes, measurement, mediaChecks, Optional.empty());
    }

    public enum MediaCheck {
        READABILITY,
        DIMENSIONS,
        TIMELINE,
        COLOR,
        TRACKS
    }

    public enum CheckResult {
        PASSED,
        FAILED,
        NOT_VERIFIED
    }

    public PublicationEvidence {
        if (sourceBytes <= 0 || candidateBytes <= 0) {
            throw new IllegalArgumentException("The source and candidate sizes must be positive");
        }
        Objects.requireNonNull(measurement, "measurement");
        Objects.requireNonNull(outputAudioCodec, "outputAudioCodec");
        mediaChecks = Map.copyOf(mediaChecks);
    }
}
