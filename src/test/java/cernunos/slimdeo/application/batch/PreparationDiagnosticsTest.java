// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import cernunos.slimdeo.application.execution.WorkerWait;
import cernunos.slimdeo.application.execution.WorkerWait.Kind;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Scope;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Snapshot;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Status;
import cernunos.slimdeo.application.files.BatchFiles.ScanProgress;
import cernunos.slimdeo.application.files.ReadProgress;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PreparationDiagnosticsTest {
    private final AtomicLong clock = new AtomicLong();
    private final MemoryStore store = new MemoryStore();
    private final PreparationDiagnostics diagnostics = new PreparationDiagnostics(store, clock::get, null);

    @Test
    void earlyLaunchAndInterruptedReceiptRemainHonestWithoutNativeMeasurements() {
        diagnostics.launch();
        assertEquals("IN_PROGRESS", current(Scope.LAUNCH).get("status"));
        assertFalse(current(Scope.LAUNCH).containsKey("phase"));
        assertFalse(current(Scope.LAUNCH).containsKey("activity"));
        advance(15);
        diagnostics.flush(); // A process killed here would leave this snapshot, not COMPLETE.
        assertEquals(15000L, current(Scope.LAUNCH).get("elapsed_ms"));
        var interrupted = store.current.get(Scope.LAUNCH);

        var restarted = new PreparationDiagnostics(store, clock::get, null);
        restarted.launch().finish(Status.COMPLETE);
        restarted.flush();
        assertSame(interrupted, store.previous.get(Scope.LAUNCH));
        assertEquals("COMPLETE", current(Scope.LAUNCH).get("status"));
        diagnostics.close(); // Displaced older process cannot turn the new receipt into CANCELLED.
        assertEquals("COMPLETE", current(Scope.LAUNCH).get("status"));
        restarted.close();
    }

    @Test
    void reportsActualProgressThenUnmeasuredWaitingAndFailureWithoutInventingCause() {
        var capture = diagnostics.start(Scope.RESTORE);
        try (var observations = new PreparationObservations(capture::observe, clock::get)) {
            var phase = new RunPreparation(RunPreparation.Phase.RECOVER_QUEUE);
            observations.accept(phase.reading(new ReadProgress(25, 100, Duration.ofSeconds(1), ReadProgress.Purpose.OUTPUT)));
            diagnostics.flush();
            assertEquals(25L, current(Scope.RESTORE).get("bytes"));
            assertEquals("MEASURED", current(Scope.RESTORE).get("activity"));
            advance(12);
            observations.heartbeat();
            diagnostics.flush();
            assertEquals("NO_RECENT_PROGRESS", current(Scope.RESTORE).get("activity"));
            assertEquals(12000L, current(Scope.RESTORE).get("since_change_ms"));
            assertFalse(current(Scope.RESTORE).containsKey("operation_eta_ms"));
            assertFalse(current(Scope.RESTORE).containsKey("reason"));
            capture.finish(Status.FAILED);
            observations.accept(phase);
        }
        diagnostics.close();
        assertEquals("FAILED", current(Scope.RESTORE).get("status"));
        assertEquals(25L, current(Scope.RESTORE).get("bytes"));
    }

    @Test
    void exportsOnlyAnonymousPendingOperationEvidenceAndClearsItAfterResume() throws Exception {
        var capture = diagnostics.start(Scope.RESTORE);
        try (var observations = new PreparationObservations(capture::observe, clock::get)) {
            observations.observeWork(() -> {
                var phase = new RunPreparation(RunPreparation.Phase.RECOVER_QUEUE);
                observations.accept(phase);
                WorkerWait.during(Kind.FILE_OPEN, () -> {
                    advance(12);
                    observations.heartbeat();
                    diagnostics.flush();
                    assertEquals("FILE_OPEN", current(Scope.RESTORE).get("pending_operation"));
                    assertEquals(12000L, current(Scope.RESTORE).get("pending_ms"));
                    assertFalse(current(Scope.RESTORE).containsKey("reason"));
                    assertFalse(current(Scope.RESTORE).containsKey("operation_eta_ms"));
                    return null;
                });
                observations.accept(phase.reading(new ReadProgress(25, 100, Duration.ofSeconds(1))));
                diagnostics.flush();
                assertEquals("MEASURED", current(Scope.RESTORE).get("activity"));
                assertFalse(current(Scope.RESTORE).containsKey("pending_operation"));
                return null;
            });
            capture.finish(Status.COMPLETE);
        }
        diagnostics.close();
    }

    @Test
    void newestDiscoveryDisplacesObsoleteAndPreservesCancelledPartialCounts() {
        var phase = new RunPreparation(RunPreparation.Phase.DISCOVERY_SCAN);
        var old = diagnostics.start(Scope.DISCOVERY);
        old.observe(phase.discovering(new DiscoveryProgress.Scan(new ScanProgress(4, 20, 2))));
        diagnostics.flush();
        var next = diagnostics.start(Scope.DISCOVERY);
        old.observe(phase.discovering(new DiscoveryProgress.Scan(new ScanProgress(80, 90, 100))));
        next.observe(new RunPreparation(RunPreparation.Phase.DISCOVERY_IDENTITIES)
                .discovering(new DiscoveryProgress.Count(2, 5)));
        diagnostics.flush();
        assertEquals("SUPERSEDED", store.previous.get(Scope.DISCOVERY).fields().get("status"));
        assertEquals(20L, store.previous.get(Scope.DISCOVERY).fields().get("files"));
        next.finish(Status.CANCELLED);
        old.finish(Status.COMPLETE);
        diagnostics.close();
        assertEquals("CANCELLED", current(Scope.DISCOVERY).get("status"));
        assertEquals(2L, current(Scope.DISCOVERY).get("completed"));
        assertEquals(5L, current(Scope.DISCOVERY).get("total"));
        assertFalse(current(Scope.DISCOVERY).containsKey("files"));
    }

    @Test
    void storageFailureIsNotMediaFailureAndPurgeDoesNotResurrectReceipts() {
        store.unavailable = true;
        var capture = diagnostics.launch();
        assertTrue(store.current.isEmpty());
        store.unavailable = false;
        capture.finish(Status.COMPLETE);
        diagnostics.flush();
        assertEquals("COMPLETE", current(Scope.LAUNCH).get("status"));
        diagnostics.start(Scope.DISCOVERY);
        diagnostics.forget();
        store.current.clear();
        diagnostics.close();
        assertTrue(store.current.isEmpty());
    }

    @Test
    void blockedDiagnosticDiskDoesNotBlockProgressOrCancellation() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var stalled = new PreparationDiagnostics.Store() {
            @Override
            public void begin(Snapshot snapshot) throws IOException {
                entered.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) {
                        throw new IOException("test did not release storage");
                    }
                    store.begin(snapshot);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw new IOException(stopped);
                }
            }

            @Override
            public boolean replace(Snapshot expected, Snapshot next) {
                return store.replace(expected, next);
            }
        };
        try (var asynchronous = new PreparationDiagnostics(stalled)) {
            var capture = asynchronous.start(Scope.DISCOVERY);
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                var progress = new FutureTask<Void>(() -> {
                    capture.observe(new RunPreparation(RunPreparation.Phase.DISCOVERY_SCAN));
                    capture.finish(Status.CANCELLED);
                    return null;
                });
                Thread.ofPlatform().daemon().start(progress);
                progress.get(5, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
        }
        assertEquals("CANCELLED", current(Scope.DISCOVERY).get("status"));
    }

    private Map<String, Object> current(Scope scope) {
        return store.current.get(scope).fields();
    }

    private void advance(long seconds) {
        clock.addAndGet(Duration.ofSeconds(seconds).toNanos());
    }

    private static final class MemoryStore implements PreparationDiagnostics.Store {
        private final Map<Scope, Snapshot> current = new EnumMap<>(Scope.class);
        private final Map<Scope, Snapshot> previous = new EnumMap<>(Scope.class);
        private boolean unavailable;

        @Override
        public void begin(Snapshot snapshot) throws IOException {
            if (unavailable) {
                throw new IOException("private path must not enter the receipt");
            }
            var old = current.put(snapshot.scope(), snapshot);
            if (old != null) {
                previous.put(snapshot.scope(), old);
            }
        }

        @Override
        public boolean replace(Snapshot expected, Snapshot next) {
            return current.replace(next.scope(), expected, next);
        }
    }
}
