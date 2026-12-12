// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import io.github.cernunos.slimdeo.application.Av1ConversionResult;
import io.github.cernunos.slimdeo.application.BatchFiles.FileIdentity;
import io.github.cernunos.slimdeo.application.BatchPlan;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.State;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.Update;
import io.github.cernunos.slimdeo.application.DurableAv1Batch.Snapshot;
import io.github.cernunos.slimdeo.exposition.javafx.BatchReport.Outcome;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BatchReportTest {
    @Test
    void countsEveryPlanEntryAndOnlySumsMeasuredPublishedSavings() {
        var plan = new ArrayList<BatchPlan.Entry>();
        for (int index = 0; index < 8; index++) {
            plan.add(ready(index));
        }
        plan.add(new BatchPlan.Entry(Path.of("blocked.mp4"), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of(BatchPlan.Problem.SOURCE_UNAVAILABLE)));
        var updates = List.of(
                update(0, State.PUBLISHED, result(0, 2048, 1024, null)),
                update(1, State.PUBLISHED, result(1, 2000, 1500, null)),
                update(2, State.PUBLISHED, null),
                update(3, State.REJECTED, result(3, 10_000, 900, "BELOW_QUALITY_TARGET")),
                update(4, State.CONFLICT, null),
                update(5, State.FAILED, null),
                update(6, State.INTERRUPTED, null),
                update(7, State.NOT_RUN, null));
        var report = BatchReport.from(new Snapshot(UUID.randomUUID(), new BatchPlan(plan), 97, updates, true));

        assertEquals(9, report.total());
        assertEquals(Map.of(Outcome.SAVED, 3, Outcome.REJECTED, 1, Outcome.CONFLICT, 1,
                Outcome.FAILED, 1, Outcome.INCOMPLETE, 2, Outcome.BLOCKED, 1), report.counts());
        assertEquals(2, report.measuredOutputs());
        assertEquals(1524.0, report.savedBytes());
        var french = new Messages(Locale.FRENCH);
        assertEquals("Bilan du lot · 9 fichiers", french.format("batch.results.title", report.total()));
        assertEquals("Espace économisé  1,49 Kio · Sorties mesurées 2/3", french.batchSavings(report));
    }

    @Test
    void reportsUnavailableSavingsForAnOlderSavedRow() {
        var plan = new BatchPlan(List.of(ready(0)));
        var report = BatchReport.from(new Snapshot(UUID.randomUUID(), plan, 95,
                List.of(update(0, State.PUBLISHED, result(0, 0, 0, null))), false));

        var english = new Messages(Locale.ENGLISH);
        assertEquals("Batch results · 1 file", english.format("batch.results.title", report.total()));
        assertEquals("Space savings are unavailable for this batch.", english.batchSavings(report));
    }

    private static BatchPlan.Entry ready(int index) {
        var root = Path.of("videos").toAbsolutePath();
        Path source = root.resolve(index + ".mp4");
        var identity = new FileIdentity(source, Optional.empty(), 2000, Instant.EPOCH, Instant.EPOCH);
        return new BatchPlan.Entry(source, Optional.of(identity), Optional.of(root),
                Optional.of(root.resolve(index + "-av1.mkv")), Optional.empty());
    }

    private static Update update(int index, State state, Av1ConversionResult result) {
        return new Update(index, state, Optional.empty(), Optional.ofNullable(result), Optional.empty());
    }

    private static Av1ConversionResult result(int index, long original, long output, String reason) {
        var score = BigDecimal.valueOf(reason == null ? 98 : 96);
        return new Av1ConversionResult(Path.of(index + "-av1.mkv"), 97, 30, Optional.of(score),
                original, output, Optional.ofNullable(reason), false);
    }
}
