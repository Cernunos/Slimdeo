// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import cernunos.slimdeo.domain.quality.QualityTarget;

/** Presents the final full-file assessment and the outcome of publication. */
public record Av1ConversionResult(Path destination, int targetVmaf, int crf, Optional<BigDecimal> vmafScore,
                                  long sourceBytes, long candidateBytes, Optional<String> rejectionCode,
                                  boolean cleanupWarning, Optional<PassageReport> passage, Optional<String> outputAudioCodec,
                                  List<StageCost> costs, Optional<ChromaReport> chroma,
                                  Optional<PublicationReceipt> publicationReceipt,
                                  Optional<CrfSearchTrace> searchTrace) {
    public Av1ConversionResult {
        costs = List.copyOf(costs);
        Objects.requireNonNull(publicationReceipt);
        Objects.requireNonNull(searchTrace);
        publicationReceipt.ifPresent(proof -> {
            BigDecimal minimum = QualityTarget.forPoints(targetVmaf).minimumScore();
            if (rejectionCode.isPresent() || crf <= 0 || crf > 63 || candidateBytes <= 0 || candidateBytes >= sourceBytes
                    || vmafScore.filter(score -> score.compareTo(minimum) >= 0
                            && score.compareTo(BigDecimal.valueOf(100)) <= 0).isEmpty()
                    || chroma.filter(proof::matchesChroma).isEmpty()) {
                throw new IllegalArgumentException("The result does not support a complete publication receipt");
            }
        });
    }

    public Av1ConversionResult(Path destination, int targetVmaf, int crf, Optional<BigDecimal> vmafScore,
                               long sourceBytes, long candidateBytes, Optional<String> rejectionCode,
                               boolean cleanupWarning, Optional<PassageReport> passage, Optional<String> outputAudioCodec,
                               List<StageCost> costs, Optional<ChromaReport> chroma,
                               Optional<PublicationReceipt> publicationReceipt) {
        this(destination, targetVmaf, crf, vmafScore, sourceBytes, candidateBytes, rejectionCode, cleanupWarning,
                passage, outputAudioCodec, costs, chroma, publicationReceipt, Optional.empty());
    }

    public Av1ConversionResult(Path destination, int targetVmaf, int crf, Optional<BigDecimal> vmafScore,
                               long sourceBytes, long candidateBytes, Optional<String> rejectionCode,
                               boolean cleanupWarning, Optional<PassageReport> passage, Optional<String> outputAudioCodec,
                               List<StageCost> costs, Optional<ChromaReport> chroma) {
        this(destination, targetVmaf, crf, vmafScore, sourceBytes, candidateBytes, rejectionCode, cleanupWarning,
                passage, outputAudioCodec, costs, chroma, Optional.empty());
    }

    public Av1ConversionResult(Path destination, int targetVmaf, int crf, Optional<BigDecimal> vmafScore,
                               long sourceBytes, long candidateBytes, Optional<String> rejectionCode,
                               boolean cleanupWarning) {
        this(destination, targetVmaf, crf, vmafScore, sourceBytes, candidateBytes, rejectionCode, cleanupWarning,
                Optional.empty(), Optional.empty(), List.of());
    }

    public Av1ConversionResult(Path destination, int targetVmaf, int crf, Optional<BigDecimal> vmafScore,
                               long sourceBytes, long candidateBytes, Optional<String> rejectionCode,
                               boolean cleanupWarning, Optional<PassageReport> passage, Optional<String> outputAudioCodec) {
        this(destination, targetVmaf, crf, vmafScore, sourceBytes, candidateBytes, rejectionCode, cleanupWarning,
                passage, outputAudioCodec, List.of());
    }

    public Av1ConversionResult(Path destination, int targetVmaf, int crf, Optional<BigDecimal> vmafScore,
                               long sourceBytes, long candidateBytes, Optional<String> rejectionCode,
                               boolean cleanupWarning, Optional<PassageReport> passage, Optional<String> outputAudioCodec,
                               List<StageCost> costs) {
        this(destination, targetVmaf, crf, vmafScore, sourceBytes, candidateBytes, rejectionCode, cleanupWarning,
                passage, outputAudioCodec, costs, Optional.empty());
    }

    public boolean published() {
        return rejectionCode.isEmpty();
    }

    /** Cumulative processing stages measured for this result, including repeated encoding attempts. */
    public Optional<Duration> processingTime() {
        return costs.stream().map(StageCost::elapsed).reduce(Duration::plus);
    }

    Av1ConversionResult withCleanupWarning() {
        return new Av1ConversionResult(destination, targetVmaf, crf, vmafScore, sourceBytes, candidateBytes,
                rejectionCode, true, passage, outputAudioCodec, costs, chroma, publicationReceipt, searchTrace);
    }

    Av1ConversionResult withCosts(List<StageCost> measuredCosts) {
        return new Av1ConversionResult(destination, targetVmaf, crf, vmafScore, sourceBytes, candidateBytes,
                rejectionCode, cleanupWarning, passage, outputAudioCodec, measuredCosts, chroma, publicationReceipt, searchTrace);
    }

    Av1ConversionResult withSearchTrace(CrfSearchTrace trace) {
        return new Av1ConversionResult(destination, targetVmaf, crf, vmafScore, sourceBytes, candidateBytes,
                rejectionCode, cleanupWarning, passage, outputAudioCodec, costs, chroma, publicationReceipt, Optional.of(trace));
    }
}
