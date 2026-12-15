// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.infrastructure.files.LocalBatchStore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExecutionCheckpointTest {
    @TempDir
    Path directory;

    @Test
    void persistsOnlyAnonymousObservationsAndThrottlesRepetitiveWrites() throws Exception {
        var store = new LocalBatchStore(directory);
        var path = store.executionCheckpointPath();
        var clock = new AtomicLong();
        try (var locked = store.open()) {
            var checkpoint = new ExecutionCheckpoint(locked, clock::get);
            assertTrue(Files.readString(path).contains("\"status\": \"PREPARING\""));
            checkpoint.prepared(3);
            checkpoint.observe(reading(10));
            String first = Files.readString(path);
            assertTrue(first.contains("\"bytes\": 10"));
            assertTrue(first.contains("\"row_count\": 3"));
            assertTrue(first.contains("\"average_bps\": 10"));
            checkpoint.observe(reading(20));
            assertEquals(first, Files.readString(path));
            clock.set(Duration.ofSeconds(2).toNanos());
            checkpoint.observe(reading(30));
            assertTrue(Files.readString(path).contains("\"bytes\": 30"));
            checkpoint.observe(new Update(0, State.FAILED, Optional.empty(), Optional.empty(),
                    Optional.of(new IOException("private-file.mkv"))));
            checkpoint.finish(ExecutionCheckpoint.Status.COMPLETE);
            var completed = Files.readString(path);
            assertTrue(completed.contains("\"status\": \"COMPLETE\""));
            assertTrue(completed.contains("\"state\": \"FAILED\""));
            assertTrue(completed.contains("\"resolved_this_run\": 1"));
            assertFalse(completed.contains("private-file"));
            assertFalse(completed.contains(directory.toString()));
            locked.purge();
            assertFalse(Files.exists(path));
        }
    }

    @Test
    void recordsCancellationWithoutConsumingTheInterrupt() throws Exception {
        var store = new LocalBatchStore(directory);
        try (var locked = store.open()) {
            var checkpoint = new ExecutionCheckpoint(locked);
            Thread.currentThread().interrupt();
            try {
                checkpoint.finish(ExecutionCheckpoint.Status.CANCELLED);
                assertTrue(Thread.currentThread().isInterrupted());
            } finally {
                Thread.interrupted();
            }
            assertTrue(Files.readString(store.executionCheckpointPath()).contains("\"status\": \"CANCELLED\""));
        }
    }

    @Test
    void recordsPreparationAndItsFailureWithoutAFalseRowOrPrivateCause() throws Exception {
        var store = new LocalBatchStore(directory);
        try (var locked = store.open()) {
            var checkpoint = new ExecutionCheckpoint(locked);
            var prep = new RunPreparation(RunPreparation.Phase.RETRY_CHECKS);
            checkpoint.observe(prep);
            checkpoint.observe(prep.reading(new ReadProgress(12, 100, Duration.ofSeconds(1), ReadProgress.Purpose.OUTPUT)));
            checkpoint.failed(new BatchActionException(BatchActionException.Reason.SOURCE_CHANGED,
                    new IOException("private-file.mkv")));
            String json = Files.readString(store.executionCheckpointPath());
            assertTrue(json.contains("\"status\": \"FAILED\""));
            assertTrue(json.contains("\"phase\": \"RETRY_CHECKS\""));
            assertTrue(json.contains("\"read_purpose\": \"OUTPUT\""));
            assertTrue(json.contains("\"reason\": \"SOURCE_CHANGED\""));
            assertFalse(json.contains("\"row\":"));
            assertFalse(json.contains("private-file"));
        }
    }

    private static Update reading(long bytes) {
        var read = new ReadProgress(bytes, 100, Duration.ofSeconds(1));
        return new Update(0, State.RUNNING, Optional.of(ConversionStage.VALIDATING), Optional.empty(),
                Optional.empty(), read.fraction(), OptionalInt.empty(), Optional.empty(), Optional.of(read));
    }
}
