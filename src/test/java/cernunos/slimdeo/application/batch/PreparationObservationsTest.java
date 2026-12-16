// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;
import cernunos.slimdeo.application.files.ReadProgress;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PreparationObservationsTest {
    @Test
    void reportsUnmeasuredWaitingAndRealReadProgressThenDiscardsLateEvents() {
        var time = new AtomicLong();
        var received = new ArrayList<RunPreparation>();
        var observations = new PreparationObservations(received::add, time::get);
        var workspace = new RunPreparation(RunPreparation.Phase.RECOVER_WORKSPACE);
        observations.accept(workspace);
        assertTrue(received.getLast().fraction().isEmpty());
        assertEquals(ExecutionTiming.Activity.UNMEASURED, received.getLast().timing().orElseThrow().activity());
        time.set(Duration.ofSeconds(10).toNanos());
        observations.heartbeat();
        assertEquals(ExecutionTiming.Activity.NO_RECENT_PROGRESS, received.getLast().timing().orElseThrow().activity());
        assertTrue(received.getLast().timing().orElseThrow().operationEta().isEmpty());

        var queue = new RunPreparation(RunPreparation.Phase.RECOVER_QUEUE);
        observations.accept(queue);
        observations.accept(queue.reading(new ReadProgress(25, 100, Duration.ofSeconds(1), ReadProgress.Purpose.OUTPUT)));
        assertEquals(0.25, received.getLast().fraction().orElseThrow());
        assertEquals(ExecutionTiming.Activity.MEASURED, received.getLast().timing().orElseThrow().activity());
        assertEquals(Duration.ZERO, received.getLast().timing().orElseThrow().rowElapsed());

        observations.close();
        int count = received.size();
        observations.accept(workspace);
        time.set(Duration.ofSeconds(30).toNanos());
        observations.heartbeat();
        assertEquals(count, received.size());
    }
    @Test
    void discoveryCountsAreActivityEvidenceButNeverAnEta() {
        var time = new AtomicLong();
        var received = new ArrayList<RunPreparation>();
        var observations = new PreparationObservations(received::add, time::get);
        var phase = new RunPreparation(RunPreparation.Phase.DISCOVERY_IDENTITIES);
        observations.accept(phase.discovering(new DiscoveryProgress.Count(0, 10)));
        time.set(Duration.ofSeconds(2).toNanos());
        var progress = phase.discovering(new DiscoveryProgress.Count(1, 10));
        observations.accept(progress);
        assertEquals(0.1, received.getLast().fraction().orElseThrow());
        assertEquals(ExecutionTiming.Activity.MEASURED, received.getLast().timing().orElseThrow().activity());
        time.set(Duration.ofSeconds(12).toNanos());
        observations.accept(progress);
        observations.heartbeat();
        assertEquals(ExecutionTiming.Activity.NO_RECENT_PROGRESS, received.getLast().timing().orElseThrow().activity());
        time.set(Duration.ofSeconds(14).toNanos());
        observations.accept(phase.discovering(new DiscoveryProgress.Count(2, 10)));
        assertEquals(ExecutionTiming.Activity.MEASURED, received.getLast().timing().orElseThrow().activity());
        assertTrue(received.stream().allMatch(event -> event.timing().orElseThrow().operationEta().isEmpty()));
        observations.close();
    }
}
