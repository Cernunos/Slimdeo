// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.batch.BatchOutcome;
import cernunos.slimdeo.application.batch.BatchOutcome.Outcome;
import cernunos.slimdeo.application.batch.BatchProcessingTime;
import cernunos.slimdeo.application.batch.BatchQuality;
import cernunos.slimdeo.application.batch.BatchSavings;
import cernunos.slimdeo.application.batch.BatchSavings.ScoreRange;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchStatisticsPresentationTest {
    @Test
    void absoluteScaleUsesExactBytesAndCoversUnmeasuredOriginalRows() {
        var scale = StorageScale.covering(BigInteger.valueOf(401_280_000));
        assertEquals(BigInteger.valueOf(420_000_000), scale.maximum());
        double outputs = scale.fraction(BigInteger.valueOf(94_440_000));
        double savings = scale.fraction(BigInteger.valueOf(266_840_000));
        double retained = scale.fraction(BigInteger.valueOf(40_000_000));
        assertEquals(401_280_000.0 / 420_000_000, outputs + savings + retained, 1e-12);
        assertEquals(0.0, StorageScale.covering(BigInteger.ZERO).fraction(BigInteger.ZERO));
        var huge = BigInteger.valueOf(Long.MAX_VALUE).multiply(BigInteger.TWO);
        assertTrue(StorageScale.covering(huge).maximum().compareTo(huge) >= 0);
        assertTrue(StorageScale.covering(huge).fraction(huge) <= 1);
    }

    @Test
    void preservesUnknownEvidenceAndDoesNotRoundAnUnmetTargetUp() {
        var messages = new Messages(Locale.ENGLISH);
        var text = new BatchQualityMessages(messages);
        var range = Optional.of(new ScoreRange(new BigDecimal("96.999999"), new BigDecimal("98.96")));
        var quality = new BatchQuality(3, List.of(95, 97), 1, 1, 1, 3, 3, range, 1, 0,
                Optional.of(new BigDecimal("19.75")), 1, Optional.of(new BigDecimal("93.2")),
                Optional.of(new BigDecimal("89.25")));
        assertEquals("96.99–98.96", text.recordedRange(quality));
        assertEquals("1/3", text.compliance(quality));
        assertTrue(text.proofCoverage(quality).contains("0/3"));
        assertTrue(text.proofCoverage(quality).contains("unknown 3"));
        assertTrue(text.scoreCoverage(quality).contains("95 / 97"));
        assertTrue(text.targetExceptions(quality).contains("unknown 1"));
        assertTrue(text.chroma(quality).contains("19.75 dB"));
        assertTrue(text.passages(quality).contains("89.25"));
    }

    @Test
    void showsTheUnknownCountOnlyWhenSomePublishedReceiptsAreMissing() {
        for (var locale : DesktopLanguages.available()) {
            var messages = new Messages(locale);
            var full = messages.format("batch.statistics.proofCoverage", 9, 9, 0);
            var partial = messages.format("batch.statistics.proofCoverage", 5, 9, 4);
            assertFalse(full.contains(" · "), locale::toLanguageTag);
            assertTrue(partial.contains(" · "), locale::toLanguageTag);
            assertFalse(partial.contains("{"), locale::toLanguageTag);
        }
    }

    @Test
    void presentsHugeValuesInGigabytesAndUnknownRetainedSizesWithoutInventingData() {
        var messages = new Messages(Locale.ENGLISH);
        var text = new BatchSavingsMessages(messages);
        var huge = BigInteger.valueOf(Long.MAX_VALUE).multiply(BigInteger.TWO);
        var savings = new BatchSavings.Summary(2, 1, 1, huge, BigInteger.ONE, Optional.empty());
        var quality = new BatchQuality(1, List.of(95), 0, 0, 1, 1, 0, Optional.empty(), 0, 0,
                Optional.empty(), 0, Optional.empty(), Optional.empty());
        var summary = new BatchOutcome.Summary(Map.of(Outcome.SAVED, 1, Outcome.BLOCKED, 1), savings, quality,
                BigInteger.ZERO, 0);
        assertTrue(text.amount(savings).endsWith("GB"));
        assertTrue(text.gainRate(savings).startsWith("<"));
        assertEquals(messages.text("analysis.unavailable"), text.retainedSize(summary));
        assertTrue(text.barDescription(summary).contains(text.exactBytes(huge.subtract(BigInteger.ONE))));
        var report = new BatchOutcome(summary, List.of(), new BatchProcessingTime(1, 1,
                Optional.of(Duration.ofSeconds(1))), Optional.empty());
        assertTrue(new BatchQualityMessages(messages).wallTime(report).contains(messages.text("analysis.unavailable")));
    }
}
