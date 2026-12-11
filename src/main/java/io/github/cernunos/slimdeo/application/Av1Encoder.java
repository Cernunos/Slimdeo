// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;

public interface Av1Encoder {
    BigDecimal sampleScore(Path source, Duration sourceDuration, Path workDirectory, int crf)
            throws IOException, InterruptedException;

    void encode(Path source, Path candidate, int crf) throws IOException, InterruptedException;
}
