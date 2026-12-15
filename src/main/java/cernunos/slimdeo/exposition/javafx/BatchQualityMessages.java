// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.math.BigDecimal;
import java.util.stream.Collectors;
import cernunos.slimdeo.application.batch.BatchOutcome;
import cernunos.slimdeo.application.batch.BatchProcessingTime;
import cernunos.slimdeo.application.batch.BatchQuality;
import cernunos.slimdeo.application.batch.BatchSavings;

/** Formats recorded evidence without equating it with current integrity or a complete proof receipt. */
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
        return quality.published() == 0 ? "" : messages.format("batch.statistics.proofUnknown",
                quality.proofUnknown(), quality.published());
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

    private String unavailable() {
        return messages.text("analysis.unavailable");
    }
}
