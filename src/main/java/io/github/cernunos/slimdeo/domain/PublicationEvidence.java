// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/** Observations about a source and its assembled candidate, before any file is published. */
public record PublicationEvidence(long sourceBytes, long candidateBytes, Optional<VmafMeasurement> measurement,
                                  Map<MediaCheck, CheckResult> mediaChecks, Optional<String> outputAudioCodec,
                                  OptionalLong expectedFrameCount, Optional<ChromaMeasurement> chroma) {
    public PublicationEvidence(long sourceBytes, long candidateBytes, Optional<VmafMeasurement> measurement,
                               Map<MediaCheck, CheckResult> mediaChecks) {
        this(sourceBytes, candidateBytes, measurement, mediaChecks, Optional.empty());
    }

    public PublicationEvidence(long sourceBytes, long candidateBytes, Optional<VmafMeasurement> measurement,
                               Map<MediaCheck, CheckResult> mediaChecks, Optional<String> outputAudioCodec) {
        this(sourceBytes, candidateBytes, measurement, mediaChecks, outputAudioCodec, OptionalLong.empty(), Optional.empty());
    }

    public enum MediaCheck {
        READABILITY,
        DIMENSIONS,
        TIMELINE,
        COLOR,
        CAMERA_ARCHIVE,
        AUDIO_COPY,
        TRACKS;

        /** The archive and audio results can give more precise reasons for a track refusal. */
        public boolean requiredForProof() {
            return this != CAMERA_ARCHIVE && this != AUDIO_COPY;
        }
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
        Objects.requireNonNull(expectedFrameCount, "expectedFrameCount");
        Objects.requireNonNull(chroma, "chroma");
        if (expectedFrameCount.isPresent() && expectedFrameCount.getAsLong() <= 0) {
            throw new IllegalArgumentException("The expected frame count must be positive");
        }
        mediaChecks = Map.copyOf(mediaChecks);
    }
}
