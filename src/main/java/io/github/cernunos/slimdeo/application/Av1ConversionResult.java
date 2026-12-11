// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Optional;

/** Presents the final full-file assessment and the outcome of publication. */
public record Av1ConversionResult(Path destination, int targetVmaf, int crf, Optional<BigDecimal> vmafScore,
                                  long sourceBytes, long candidateBytes, Optional<String> rejectionCode,
                                  boolean cleanupWarning, Optional<PassageReport> passage, Optional<String> outputAudioCodec) {
    public Av1ConversionResult(Path destination, int targetVmaf, int crf, Optional<BigDecimal> vmafScore,
                               long sourceBytes, long candidateBytes, Optional<String> rejectionCode,
                               boolean cleanupWarning) {
        this(destination, targetVmaf, crf, vmafScore, sourceBytes, candidateBytes, rejectionCode, cleanupWarning,
                Optional.empty(), Optional.empty());
    }

    public boolean published() {
        return rejectionCode.isEmpty();
    }

    Av1ConversionResult withCleanupWarning() {
        return new Av1ConversionResult(destination, targetVmaf, crf, vmafScore, sourceBytes, candidateBytes,
                rejectionCode, true, passage, outputAudioCodec);
    }
}
