// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.OptionalInt;
import io.github.cernunos.slimdeo.domain.VmafMeasurement;

public interface Av1Encoder {
    BigDecimal sampleScore(Path source, Duration sourceDuration, Path workDirectory, int crf)
            throws IOException, InterruptedException;

    /** A frame-weighted score across all excerpts encoded with the specified recipe. */
    default Sample sample(Path source, Duration sourceDuration, Path workDirectory, int crf)
            throws IOException, InterruptedException {
        return new Sample(sampleScore(source, sourceDuration, workDirectory, crf), Optional.empty());
    }

    default OptionalInt preset() {
        return OptionalInt.empty();
    }

    void encode(Path source, Path candidate, int crf) throws IOException, InterruptedException;

    default void encode(Path source, Path candidate, int crf, AudioMode audioMode)
            throws IOException, InterruptedException {
        if (audioMode != AudioMode.COPY) {
            throw new UnsupportedSourceException("This encoder only supports copying audio.");
        }
        encode(source, candidate, crf);
    }

    record Sample(BigDecimal score, Optional<VmafMeasurement> measurement) {
    }
}
