// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;
import cernunos.slimdeo.application.batch.AnalysisObservations.Snapshot;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.FileIdentity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AnalysisObservationsTest {
    private final AtomicLong clock = new AtomicLong();
    private final ArrayList<Snapshot> snapshots = new ArrayList<>();
    private final BatchPlan plan = new BatchPlan(List.of(entry("a"),
            entry("duplicate").withProblem(BatchPlan.Problem.DUPLICATE_SOURCE),
            entry("occupied").withProblem(BatchPlan.Problem.DESTINATION_EXISTS)));

    @Test
    void observesToolCheckRowsAndWorkspaceEstimateWithoutCreatingConversionOutcomes() {
        var observations = new AnalysisObservations(plan, snapshots::add, clock::get);
        observations.preparing(RunPreparation.Phase.ANALYSIS_TOOLS);
        assertEquals(2, last().total());
        advance(10);
        observations.heartbeat();
        assertTrue(last().row().isEmpty());
        assertEquals(ExecutionTiming.Activity.NO_RECENT_PROGRESS, last().preparation().orElseThrow().timing().orElseThrow().activity());
        observations.rowStarted(0);
        assertEquals(0, last().completed());
        assertEquals(State.RUNNING, last().row().orElseThrow().state());
        observations.progress(0, sample(0));
        advance(1);
        observations.progress(0, sample(0.1));
        advance(1);
        observations.progress(0, sample(0.2));
        assertEquals(Duration.ofSeconds(8), last().row().orElseThrow().timing().orElseThrow().operationEta().orElseThrow());
        observations.rowFinished();
        int count = snapshots.size();
        advance(20);
        observations.heartbeat();
        assertEquals(count, snapshots.size());
        observations.rowStarted(2);
        assertEquals(1, last().completed());
        assertEquals(2, last().row().orElseThrow().index());
        assertEquals(Duration.ZERO, last().row().orElseThrow().timing().orElseThrow().rowElapsed());
        observations.rowFinished();
        observations.preparing(RunPreparation.Phase.ANALYSIS_SPACE);
        assertEquals(2, last().completed());
        assertEquals(2, last().total());
        assertTrue(last().row().isEmpty());
        assertTrue(last().preparation().isPresent());
        observations.close();
        assertTrue(snapshots.stream().flatMap(s -> s.row().stream()).allMatch(r -> r.state() == State.RUNNING));
    }

    @Test
    void cancellationStopsHeartbeatAndDoesNotCountAnInterruptedRowAsCompleted() {
        var observations = new AnalysisObservations(plan, snapshots::add, clock::get);
        observations.rowStarted(0);
        observations.progress(0, sample(0.4));
        observations.close();
        int count = snapshots.size();
        advance(20);
        observations.heartbeat();
        observations.progress(0, sample(0.5));
        assertEquals(count, snapshots.size());
        assertEquals(0, last().completed());
    }

    private Snapshot last() { return snapshots.getLast(); }
    private void advance(long seconds) { clock.addAndGet(Duration.ofSeconds(seconds).toNanos()); }
    private static ConvertAv1.Progress sample(double fraction) {
        return new ConvertAv1.Progress(ConversionStage.SAMPLING, OptionalDouble.of(fraction), OptionalInt.of(1));
    }
    private static BatchPlan.Entry entry(String name) {
        Path source = Path.of(name + ".mp4").toAbsolutePath();
        var identity = new FileIdentity(source, Optional.empty(), 100, Instant.EPOCH, Instant.EPOCH);
        return new BatchPlan.Entry(source, Optional.of(identity), Optional.of(source.getParent()),
                Optional.of(source.resolveSibling(name + ".mkv")), Optional.empty());
    }
}
