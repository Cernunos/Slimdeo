// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Path;
import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.batch.BatchOutcome.Outcome;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ChromaReport;
import cernunos.slimdeo.application.conversion.PassageReport;
import cernunos.slimdeo.application.inspection.MediaDiagnostic;
import java.util.Map;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.FileIdentity;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchOutcomeTest {
    private static final BatchRecipe DEFAULT = new BatchRecipe(97, AudioMode.COPY, VideoTreatment.PRESERVE);

    @Test
    void distinguishesHistoricalTargetComplianceFromAvailableSavingsAndCompleteProof() {
        var entries = List.of(entry(0, 1000), entry(1, 2000).withRecipe(new BatchRecipe(95, AudioMode.COPY,
                VideoTreatment.PRESERVE)), entry(2, 3000), entry(3, 4000), entry(4, 5000), entry(5, 6000));
        var updates = List.of(published(0, 97, "96.999999", 1000, PublishedOutputStatus.MATCHES),
                published(1, 95, "95", 2000, PublishedOutputStatus.MISSING),
                published(2, 95, "99", 3000, PublishedOutputStatus.MATCHES),
                published(3, 97, null, 4000, PublishedOutputStatus.REPLACED),
                published(4, 97, "100.01", 5000, PublishedOutputStatus.UNAVAILABLE));
        var outcome = BatchOutcome.from(new BatchPlan(entries), DEFAULT, updates, ignored -> Optional.empty());
        var group = outcome.overall();
        assertEquals(6, outcome.total());
        assertEquals(2, outcome.count(Outcome.SAVED));
        assertEquals(1, outcome.count(Outcome.INCOMPLETE));
        assertEquals(5, group.quality().published());
        assertEquals(1, group.quality().targetMet());
        assertEquals(1, group.quality().belowTarget());
        assertEquals(3, group.quality().targetUnknown());
        assertEquals(3, group.quality().vmafMeasured());
        assertEquals(5, group.quality().proofUnknown());
        assertEquals(List.of(95, 97), group.quality().targets());
        assertEquals(BigInteger.valueOf(2000), group.savings().savedBytes());
        assertEquals(BigInteger.valueOf(17_000), group.retainedSourceBytes());
        assertEquals(4, group.retainedSizeMeasured());
        assertTrue(outcome.wallElapsed().isEmpty());
        assertEquals(group, outcome.profiles().getFirst().summary());
    }

    @Test
    void emptyBatchDoesNotInventValues() {
        var outcome = BatchOutcome.from(new BatchPlan(List.of()), DEFAULT, List.of(), ignored -> Optional.empty());
        assertEquals(0, outcome.total());
        assertTrue(outcome.overall().savings().savingsFraction().isEmpty());
        assertTrue(outcome.overall().quality().vmaf().isEmpty());
        assertTrue(outcome.processingTime().elapsed().isEmpty());
        assertTrue(outcome.profiles().isEmpty());
    }

    @Test
    void keepsChromaAndWeakPassageEvidenceSeparateFromTargetAndSortsByRawSavings() {
        var passage = new PassageReport(new BigDecimal("93.5"), new BigDecimal("90.25"), Duration.ZERO,
                Duration.ofSeconds(1), 0, 30);
        var chroma = new ChromaReport(30, new BigDecimal("25"), new BigDecimal("24"), new BigDecimal("20"));
        var result = new Av1ConversionResult(Path.of("1.mkv"), 97, 30, Optional.of(new BigDecimal("97.01")),
                9000, 1000, Optional.empty(), false, Optional.of(passage), Optional.empty(), List.of(), Optional.of(chroma));
        var large = new Update(1, State.PUBLISHED, Optional.empty(), Optional.of(result), Optional.empty(),
                OptionalDouble.empty(), OptionalInt.empty(), Optional.of(PublishedOutputStatus.MATCHES));
        var outcome = BatchOutcome.from(new BatchPlan(List.of(entry(0, 1000), entry(1, 9000))), DEFAULT,
                List.of(published(0, 97, "98", 1000, PublishedOutputStatus.MATCHES), large),
                index -> Optional.of(new MediaDiagnostic(Map.of(MediaDiagnostic.Field.CODEC, index == 0 ? "h264" : "hevc"), List.of())));
        var quality = outcome.overall().quality();

        assertEquals(2, quality.targetMet());
        assertEquals(2, quality.proofUnknown());
        assertEquals(1, quality.chromaMeasured());
        assertEquals(1, quality.chromaMet());
        assertEquals(Optional.of(new BigDecimal("24")), quality.minimumChromaPsnr());
        assertEquals(1, quality.passageMeasured());
        assertEquals(Optional.of(new BigDecimal("93.5")), quality.minimumPercentile5());
        assertEquals(Optional.of(new BigDecimal("90.25")), quality.minimumWorstPassage());
        assertEquals(Optional.of("hevc"), outcome.profiles().getFirst().codec());
        assertEquals(1, outcome.profiles().getFirst().summary().quality().chromaMeasured());
    }

    private static BatchPlan.Entry entry(int index, long bytes) {
        var source = Path.of(index + ".mp4").toAbsolutePath();
        return new BatchPlan.Entry(source, Optional.of(new FileIdentity(source, Optional.empty(), bytes,
                Instant.EPOCH, Instant.EPOCH)), Optional.of(source.getParent()), Optional.of(Path.of(index + ".mkv")),
                Optional.empty());
    }

    private static Update published(int index, int target, String score, long bytes, PublishedOutputStatus status) {
        var result = new Av1ConversionResult(Path.of(index + ".mkv"), target, 30,
                Optional.ofNullable(score).map(BigDecimal::new), bytes, bytes / 2, Optional.empty(), false);
        return new Update(index, State.PUBLISHED, Optional.empty(), Optional.of(result), Optional.empty(),
                OptionalDouble.empty(), OptionalInt.empty(), Optional.of(status));
    }
}
