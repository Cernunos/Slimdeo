// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import cernunos.slimdeo.application.batch.BatchSavings.ScoreRange;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ChromaReport;
import cernunos.slimdeo.application.conversion.PassageReport;

/** Historical measurements of published rows, independent of present output availability.
 * A recorded score is not a versioned full-media proof receipt. */
public record BatchQuality(int published, List<Integer> targets, int targetMet, int belowTarget,
                           int targetUnknown, int proofUnknown, int vmafMeasured, Optional<ScoreRange> vmaf,
                           int chromaMeasured, int chromaMet, Optional<BigDecimal> minimumChromaPsnr,
                           int passageMeasured, Optional<BigDecimal> minimumPercentile5,
                           Optional<BigDecimal> minimumWorstPassage) {
    public BatchQuality {
        targets = List.copyOf(targets);
    }

    static boolean validVmaf(BigDecimal score) {
        return score.signum() >= 0 && score.compareTo(BigDecimal.valueOf(100)) <= 0;
    }

    static final class Accumulator {
        private final TreeSet<Integer> targets = new TreeSet<>();
        private int published;
        private int met;
        private int below;
        private int vmafMeasured;
        private int chromaMeasured;
        private int chromaMet;
        private int passageMeasured;
        private Optional<ScoreRange> vmaf = Optional.empty();
        private Optional<BigDecimal> chroma = Optional.empty();
        private Optional<BigDecimal> percentile5 = Optional.empty();
        private Optional<BigDecimal> worst = Optional.empty();

        void add(int target, boolean wasPublished, Optional<Av1ConversionResult> result) {
            targets.add(target);
            if (wasPublished) {
                published++;
                result.filter(Av1ConversionResult::published).ifPresent(value -> measure(target, value));
            }
        }

        private void measure(int target, Av1ConversionResult result) {
            result.vmafScore().filter(BatchQuality::validVmaf).ifPresent(score -> measureScore(target, result.targetVmaf(), score));
            result.chroma().ifPresent(this::measureChroma);
            result.passage().ifPresent(this::measurePassage);
        }

        private void measureScore(int target, int recordedTarget, BigDecimal score) {
            vmafMeasured++;
            vmaf = Optional.of(vmaf.map(range -> new ScoreRange(range.min().min(score), range.max().max(score)))
                    .orElseGet(() -> new ScoreRange(score, score)));
            if (recordedTarget == target) {
                if (score.compareTo(BigDecimal.valueOf(target)) >= 0) {
                    met++;
                } else {
                    below++;
                }
            }
        }

        private void measureChroma(ChromaReport report) {
            chromaMeasured++;
            if (report.meetsMinimum()) {
                chromaMet++;
            }
            chroma = minimum(chroma, report.minimumCbPsnr().min(report.minimumCrPsnr()));
        }

        private void measurePassage(PassageReport report) {
            passageMeasured++;
            percentile5 = minimum(percentile5, report.percentile5());
            worst = minimum(worst, report.worstScore());
        }

        private static Optional<BigDecimal> minimum(Optional<BigDecimal> previous, BigDecimal value) {
            return Optional.of(previous.map(value::min).orElse(value));
        }

        BatchQuality summary() {
            return new BatchQuality(published, List.copyOf(targets), met, below, published - met - below,
                    published, vmafMeasured, vmaf, chromaMeasured, chromaMet, chroma, passageMeasured, percentile5, worst);
        }
    }
}
