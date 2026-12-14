// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.StageCost;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BatchProcessingTimeTest {
    @Test
    void sumsMeasuredPhasesAndIdentifiesFinishedRowsWithMissingTimings() {
        var saved = new Av1ConversionResult(Path.of("saved.mkv"), 95, 30, Optional.empty(), 12, 4,
                Optional.empty(), false, Optional.empty(), Optional.empty(),
                List.of(cost(ConversionStage.VALIDATING, 1125), cost(ConversionStage.SAMPLING, 8563),
                        cost(ConversionStage.ENCODING, 2012), cost(ConversionStage.VERIFYING, 2640)));
        var refused = new Av1ConversionResult(Path.of("refused.mkv"), 95, 30, Optional.empty(), 12, 4,
                Optional.of("BELOW_QUALITY_TARGET"), false, Optional.empty(), Optional.empty(),
                List.of(cost(ConversionStage.SAMPLING, 1700), cost(ConversionStage.VERIFYING, 4000)));
        var updates = List.of(update(0, State.PUBLISHED, saved), update(1, State.REJECTED, refused),
                update(2, State.FAILED, null), update(3, State.INTERRUPTED, null), update(4, State.NOT_RUN, null));

        assertEquals(Optional.of(Duration.ofMillis(14340)), saved.processingTime());
        assertEquals(new BatchProcessingTime(3, 2, Optional.of(Duration.ofMillis(20040))),
                BatchProcessingTime.from(updates));
    }

    @Test
    void legacyMissingMeasurementsAreDistinctFromARecordedZero() {
        var legacy = new Av1ConversionResult(Path.of("legacy.mkv"), 95, 30, Optional.empty(), 12, 4,
                Optional.empty(), false);
        var timed = new Av1ConversionResult(Path.of("timed.mkv"), 95, 30, Optional.empty(), 12, 4,
                Optional.empty(), false, Optional.empty(), Optional.empty(),
                List.of(cost(ConversionStage.VALIDATING, 0)));

        assertEquals(new BatchProcessingTime(1, 0, Optional.empty()),
                BatchProcessingTime.from(List.of(update(0, State.PUBLISHED, legacy))));
        assertEquals(new BatchProcessingTime(1, 1, Optional.of(Duration.ZERO)),
                BatchProcessingTime.from(List.of(update(0, State.PUBLISHED, timed))));
    }

    private static Update update(int index, State state, Av1ConversionResult result) {
        return new Update(index, state, Optional.empty(), Optional.ofNullable(result), Optional.empty());
    }

    private static StageCost cost(ConversionStage stage, long milliseconds) {
        return new StageCost(stage, Duration.ofMillis(milliseconds), OptionalLong.empty());
    }
}
