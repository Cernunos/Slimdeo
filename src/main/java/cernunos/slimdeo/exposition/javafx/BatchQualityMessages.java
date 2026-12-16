// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import cernunos.slimdeo.application.batch.BatchOutcome;
import cernunos.slimdeo.application.batch.BatchProcessingTime;
import cernunos.slimdeo.application.batch.BatchQuality;
import cernunos.slimdeo.application.batch.BatchSavings;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.PassageReport;

/** Formats saved measurement and receipt coverage independently of current output availability. */
final class BatchQualityMessages {
    private final Messages messages;

    BatchQualityMessages(Messages messages) {
        this.messages = messages;
    }

    String recordedRange(BatchQuality quality) {
        return quality.vmaf().map(this::recordedRange).orElseGet(this::unavailable);
    }

    private String recordedRange(BatchSavings.ScoreRange range) {
        String min = messages.formatScore(range.min(), 2);
        String max = messages.formatScore(range.max(), 2);
        return min.equals(max) ? min : messages.format("batch.savings.range", min, max);
    }

    String targetList(BatchQuality quality) {
        return quality.targets().isEmpty() ? unavailable() : quality.targets().stream()
                .map(target -> messages.formatScore(BigDecimal.valueOf(target), 0)).collect(Collectors.joining(" / "));
    }

    String ratio(int count, int total) {
        return messages.format("batch.statistics.ratio", count, total);
    }

    String compliance(BatchQuality quality) {
        return quality.published() == 0 ? unavailable() : ratio(quality.targetMet(), quality.published());
    }

    String scoreCoverage(BatchQuality quality) {
        return messages.format("batch.statistics.scoreCoverage", quality.vmafMeasured(), quality.published(), targetList(quality));
    }

    String proofCoverage(BatchQuality quality) {
        return quality.published() == 0 ? "" : messages.format("batch.statistics.proofCoverage",
                quality.proofComplete(), quality.published(), quality.proofUnknown());
    }

    String targetExceptions(BatchQuality quality) {
        return quality.belowTarget() == 0 && quality.targetUnknown() == 0 ? ""
                : messages.format("batch.statistics.targetExceptions", quality.belowTarget(), quality.targetUnknown());
    }

    String processingTime(BatchProcessingTime timing) {
        return timing.elapsed().map(messages::formatDuration).map(elapsed ->
                timing.measured() == timing.completed() ? messages.format("batch.timing.total", elapsed)
                        : messages.format("batch.timing.partial", elapsed, timing.measured(), timing.completed()))
                .orElseGet(() -> messages.text("batch.timing.unavailable"));
    }

    String wallTime(BatchOutcome report) {
        return report.wallElapsed().map(messages::formatDuration)
                .map(elapsed -> messages.format("batch.statistics.wall", elapsed))
                .orElseGet(() -> messages.format("batch.statistics.wall", unavailable()));
    }

    String chroma(BatchQuality quality) {
        return quality.chromaMeasured() == 0 ? messages.format("batch.statistics.chromaUnavailable", quality.published())
                : messages.format("batch.statistics.chroma", quality.chromaMet(), quality.chromaMeasured(), quality.published())
                    + quality.minimumChromaPsnr().map(value -> " · " + messages.format("batch.statistics.chromaMinimum",
                        messages.formatScore(value, 2))).orElse("");
    }

    String passages(BatchQuality quality) {
        return quality.passageMeasured() == 0 ? "" : messages.format("batch.statistics.passages", quality.passageMeasured(),
                quality.published(), quality.minimumPercentile5().map(value -> messages.formatScore(value, 2)).orElseGet(this::unavailable),
                quality.minimumWorstPassage().map(value -> messages.formatScore(value, 2)).orElseGet(this::unavailable));
    }

    static void appendConversionEvidence(Messages messages, List<String> lines, Av1ConversionResult result,
                                         Optional<BigDecimal> score, String rejection) {
        lines.add(messages.format("conversion.result.target", result.targetVmaf()));
        boolean partial = "PARTIAL_VMAF_MEASUREMENT".equals(rejection);
        var reportedScore = score.filter(ignored -> !"MISSING_VMAF_MEASUREMENT".equals(rejection));
        String scoreLabel = partial ? "conversion.result.partialVmaf" : publishedScoreLabel(result);
        lines.add(reportedScore.map(value -> messages.format(scoreLabel, messages.formatScore(value, 6)))
                .orElseGet(() -> messages.text("conversion.result.vmafUnavailable")));
        if (result.published()) {
            lines.add(result.publicationReceipt().map(proof -> messages.format("conversion.result.proofComplete",
                    proof.modelVersion(), proof.measuredFrames(), proof.expectedFrames()))
                    .orElseGet(() -> messages.text("conversion.result.proofUnknown")));
        }
        var passage = !partial && reportedScore.isPresent() ? result.passage() : Optional.<PassageReport>empty();
        passage.ifPresent(value -> appendPassage(messages, lines, result.targetVmaf(), value));
        if (result.published() && passage.isEmpty()) {
            lines.add(messages.text("conversion.result.passageUnavailable"));
        }
    }

    private static String publishedScoreLabel(Av1ConversionResult result) {
        return result.published() && result.publicationReceipt().isEmpty()
                ? "conversion.result.recordedVmaf" : "conversion.result.vmaf";
    }

    private static void appendPassage(Messages messages, List<String> lines, int target, PassageReport passage) {
        lines.add(messages.format("conversion.result.percentile5", messages.formatScore(passage.percentile5(), 2)));
        lines.add(messages.format("conversion.result.worstPassage", messages.formatScore(passage.worstScore(), 2),
                messages.formatDuration(passage.start()), messages.formatDuration(passage.start().plus(passage.duration()))));
        if (passage.worstScore().compareTo(BigDecimal.valueOf(target)) < 0) {
            lines.add(messages.format("conversion.result.passageReview", target));
        }
    }

    private String unavailable() {
        return messages.text("analysis.unavailable");
    }
}
