// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.execution.WorkerWait;
import cernunos.slimdeo.application.execution.WorkerWait.Kind;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionMonitorTest {
    private final AtomicLong clock = new AtomicLong();
    private final ArrayList<Update> updates = new ArrayList<>();
    private final ExecutionMonitor monitor = new ExecutionMonitor(updates::add, clock::get);

    @Test
    void reportsHeartbeatWithoutInventingProgressAndStopsAfterTerminal() {
        monitor.accept(running(0, ConversionStage.VALIDATING, 0, OptionalDouble.empty()));
        assertEquals(ExecutionTiming.Activity.UNMEASURED, timing().activity());
        advance(1);
        monitor.heartbeat();
        assertEquals(1, updates.size());
        advance(1);
        monitor.heartbeat();
        assertTrue(timing().heartbeat());
        assertEquals(Duration.ofSeconds(2), timing().stageElapsed());
        assertTrue(updates.getLast().progress().isEmpty());
        advance(8);
        monitor.heartbeat();
        assertEquals(ExecutionTiming.Activity.NO_RECENT_PROGRESS, timing().activity());
        assertEquals(Duration.ofSeconds(10), timing().sinceChange());
        monitor.accept(new Update(0, State.INTERRUPTED, Optional.empty(), Optional.empty(), Optional.empty()));
        assertEquals(ExecutionTiming.Activity.ENDED, timing().activity());
        assertFalse(timing().heartbeat());
        int count = updates.size();
        advance(20);
        monitor.heartbeat();
        assertEquals(count, updates.size());
    }

    @Test
    void estimatesOnlyStableMeasuredOperationAndInvalidatesStaleEstimate() {
        monitor.accept(running(0, ConversionStage.ENCODING, 1, OptionalDouble.of(0)));
        advance(1);
        monitor.accept(running(0, ConversionStage.ENCODING, 1, OptionalDouble.of(0.1)));
        assertTrue(timing().operationEta().isEmpty());
        advance(1);
        monitor.accept(running(0, ConversionStage.ENCODING, 1, OptionalDouble.of(0.2)));
        assertEquals(ExecutionTiming.Activity.MEASURED, timing().activity());
        assertEquals(Duration.ofSeconds(8), timing().operationEta().orElseThrow());
        advance(2);
        monitor.heartbeat();
        assertTrue(timing().operationEta().isEmpty());
        assertEquals(Duration.ofSeconds(4), timing().stageElapsed());
        advance(1);
        monitor.accept(running(0, ConversionStage.ENCODING, 1, OptionalDouble.of(0.21)));
        assertTrue(timing().operationEta().isEmpty(), "Changed rate must not produce an ETA");
        advance(1);
        monitor.accept(running(0, ConversionStage.ENCODING, 2, OptionalDouble.of(0)));
        assertTrue(timing().operationEta().isEmpty());
        assertEquals(Duration.ofSeconds(6), timing().stageElapsed());
        advance(1);
        monitor.accept(running(0, ConversionStage.VERIFYING, 2, OptionalDouble.empty()));
        assertEquals(Duration.ZERO, timing().stageElapsed());
        assertEquals(Duration.ofSeconds(7), timing().rowElapsed());
        advance(1);
        monitor.accept(new Update(0, State.REJECTED, Optional.empty(), Optional.empty(), Optional.empty()));
        monitor.accept(running(1, ConversionStage.VALIDATING, 0, OptionalDouble.empty()));
        assertEquals(Duration.ZERO, timing().rowElapsed());
        assertEquals(Duration.ofSeconds(8), timing().batchElapsed());
    }

    @Test
    void resetsOnNewFingerprintPassAndCloseDiscardsActiveHeartbeat() {
        monitor.accept(reading(0, 0, 0, 1000));
        advance(1);
        monitor.accept(reading(0, 100, 1, 1000));
        advance(1);
        monitor.accept(reading(0, 200, 2, 1000));
        assertEquals(Duration.ofSeconds(8), timing().operationEta().orElseThrow());
        advance(1);
        monitor.accept(reading(0, 0, 0, 1000));
        assertTrue(timing().operationEta().isEmpty());
        assertEquals(ExecutionTiming.Activity.UNMEASURED, timing().activity());
        monitor.close();
        int count = updates.size();
        advance(20);
        monitor.heartbeat();
        assertEquals(count, updates.size());
    }

    @Test
    void observesRealBytesEvenWithUnknownDenominatorAndRepeatedSnapshotsDoNotHideInactivity() {
        monitor.accept(reading(0, 0, 0, 0));
        advance(1);
        monitor.accept(reading(0, 100, 1, 0));
        assertEquals(ExecutionTiming.Activity.MEASURED, timing().activity());
        assertTrue(timing().operationEta().isEmpty());
        advance(10);
        monitor.accept(reading(0, 100, 11, 0));
        assertEquals(ExecutionTiming.Activity.NO_RECENT_PROGRESS, timing().activity());
        advance(1);
        monitor.accept(reading(0, 101, 12, 0));
        assertEquals(ExecutionTiming.Activity.MEASURED, timing().activity());
        assertEquals(Duration.ZERO, timing().sinceChange());
    }

    @Test
    void cancellationBeforeFirstRowOrUnrelatedTerminalDoesNotFabricateTiming() {
        monitor.heartbeat();
        assertTrue(updates.isEmpty());
        var stopped = new Update(0, State.NOT_RUN, Optional.empty(), Optional.empty(), Optional.empty());
        monitor.accept(stopped);
        assertTrue(updates.getLast().timing().isEmpty());
    }

    @Test
    void preparationUsesTheSameClockWithoutInventingARowAndStopsBeforeConversion() {
        var before = new ArrayList<RunPreparation>();
        var monitor = new ExecutionMonitor(updates::add, before::add, clock::get);
        var phase = new RunPreparation(RunPreparation.Phase.RECOVER_QUEUE);
        monitor.prepare(phase);
        advance(10);
        monitor.heartbeat();
        assertTrue(updates.isEmpty());
        assertEquals(ExecutionTiming.Activity.NO_RECENT_PROGRESS, before.getLast().timing().orElseThrow().activity());
        monitor.prepare(phase.reading(new ReadProgress(10, 100, Duration.ofSeconds(1), ReadProgress.Purpose.OUTPUT)));
        assertEquals(ExecutionTiming.Activity.MEASURED, before.getLast().timing().orElseThrow().activity());
        monitor.prepared();
        int count = before.size();
        advance(10);
        monitor.heartbeat();
        assertEquals(count, before.size());
        monitor.accept(running(0, ConversionStage.VALIDATING, 0, OptionalDouble.empty()));
        assertEquals(Duration.ZERO, timing().rowElapsed());
        assertEquals(Duration.ofSeconds(20), timing().batchElapsed());
    }

    @Test
    void changingFingerprintPurposeResetsTheMeasuredOperation() {
        monitor.accept(reading(0, 0, 0, 1000));
        advance(1);
        monitor.accept(reading(0, 100, 1, 1000));
        advance(1);
        monitor.accept(reading(0, 200, 2, 1000));
        assertTrue(timing().operationEta().isPresent());
        var next = new ReadProgress(300, 1000, Duration.ofSeconds(3), ReadProgress.Purpose.CANDIDATE);
        monitor.accept(new Update(0, State.RUNNING, Optional.of(ConversionStage.VALIDATING), Optional.empty(),
                Optional.empty(), next.fraction(), OptionalInt.empty(), Optional.empty(), Optional.of(next)));
        assertTrue(timing().operationEta().isEmpty());
    }

    @Test
    void distinguishesBlockedReadFromUnknownAndResumesWithoutLosingMeasuredBytes() throws Exception {
        var waiting = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var task = new FutureTask<Void>(() -> {
            try (var binding = monitor.bindWorker()) {
                monitor.accept(reading(0, 100, 1, 1000));
                WorkerWait.during(Kind.FILE_READ, () -> {
                    waiting.countDown();
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("Read barrier not released");
                    }
                    return null;
                });
                monitor.accept(reading(0, 200, 12, 1000));
            }
            return null;
        });
        var thread = Thread.ofPlatform().daemon().start(task);
        try {
            assertTrue(waiting.await(5, TimeUnit.SECONDS));
            advance(2);
            monitor.heartbeat();
            assertEquals(ExecutionTiming.Activity.MEASURED, timing().activity());
            assertTrue(timing().pendingOperation().isEmpty());
            advance(10);
            monitor.heartbeat();
            assertEquals(ExecutionTiming.Activity.NO_RECENT_PROGRESS, timing().activity());
            var pending = timing().pendingOperation().orElseThrow();
            assertEquals(Kind.FILE_READ, pending.kind());
            assertEquals(Duration.ofSeconds(12), pending.elapsed());
            assertEquals(100L, updates.getLast().fingerprint().orElseThrow().bytesRead());
            assertTrue(timing().operationEta().isEmpty());
        } finally {
            release.countDown();
            thread.join(5000);
        }
        task.get(5, TimeUnit.SECONDS);
        assertEquals(ExecutionTiming.Activity.MEASURED, timing().activity());
        assertTrue(timing().pendingOperation().isEmpty());
        advance(10);
        monitor.heartbeat();
        assertEquals(ExecutionTiming.Activity.NO_RECENT_PROGRESS, timing().activity());
        assertTrue(timing().pendingOperation().isEmpty(), "A completed read cannot identify the next wait");
    }

    @Test
    void workerCancellationClearsThePendingOperationAndDoesNotContaminateTheNextRun() throws Exception {
        var phase = new RunPreparation(RunPreparation.Phase.RECOVER_QUEUE);
        var preparations = new ArrayList<RunPreparation>();
        var monitor = new ExecutionMonitor(updates::add, preparations::add, clock::get);
        try (var binding = monitor.bindWorker()) {
            monitor.prepare(phase);
            assertThrows(InterruptedException.class, () -> WorkerWait.during(Kind.FILE_METADATA, () -> {
                advance(10);
                monitor.heartbeat();
                assertEquals(Kind.FILE_METADATA, preparations.getLast().timing().orElseThrow()
                        .pendingOperation().orElseThrow().kind());
                throw new InterruptedException();
            }));
            advance(2);
            monitor.heartbeat();
            assertTrue(preparations.getLast().timing().orElseThrow().pendingOperation().isEmpty());
        }
        monitor.close();
        var next = new ExecutionMonitor(updates::add, clock::get);
        next.accept(running(0, ConversionStage.ENCODING, 1, OptionalDouble.empty()));
        advance(10);
        next.heartbeat();
        assertTrue(timing().pendingOperation().isEmpty());
    }

    private ExecutionTiming timing() {
        return updates.getLast().timing().orElseThrow();
    }

    private void advance(long seconds) {
        clock.addAndGet(Duration.ofSeconds(seconds).toNanos());
    }

    private static Update running(int row, ConversionStage stage, int attempt, OptionalDouble fraction) {
        return new Update(row, State.RUNNING, Optional.of(stage), Optional.empty(), Optional.empty(), fraction,
                attempt == 0 ? OptionalInt.empty() : OptionalInt.of(attempt));
    }

    private static Update reading(int row, long bytes, long seconds, long expected) {
        var read = new ReadProgress(bytes, expected, Duration.ofSeconds(seconds));
        return new Update(row, State.RUNNING, Optional.of(ConversionStage.VALIDATING), Optional.empty(), Optional.empty(),
                read.fraction(), OptionalInt.empty(), Optional.empty(), Optional.of(read));
    }
}
