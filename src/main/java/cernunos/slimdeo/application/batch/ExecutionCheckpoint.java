// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.files.ReadProgress;

/** Latest anonymous observation of one run, separate from the durable publication journal. */
public final class ExecutionCheckpoint {
    public static final String FILE_NAME = "execution-checkpoint.json";
    public enum Status { PREPARING, RUNNING, COMPLETE, PAUSED, CANCELLED, FAILED }

    public static final class Snapshot {
        private final Map<String, Object> fields;

        private Snapshot(Map<String, Object> fields) {
            this.fields = Map.copyOf(fields);
        }

        public Map<String, Object> fields() {
            return fields;
        }
    }

    private static final long INTERVAL = Duration.ofSeconds(2).toNanos();
    private final BatchStore.Locked store;
    private final LongSupplier clock;
    private final long started;
    private long lastWrite;
    private Status status = Status.PREPARING;
    private int rowCount;
    private int resolvedThisRun;
    private Update latest;
    private RunPreparation preparation;
    private String reason;

    ExecutionCheckpoint(BatchStore.Locked store) throws IOException {
        this(store, System::nanoTime);
    }

    ExecutionCheckpoint(BatchStore.Locked store, LongSupplier clock) throws IOException {
        this.store = store;
        this.clock = clock;
        started = clock.getAsLong();
        persist(started);
    }

    void prepared(int rows) throws IOException {
        rowCount = rows;
        status = Status.RUNNING;
        persist(clock.getAsLong());
    }

    void observe(Update update) {
        if (update.state() == State.NOT_RUN || update.timing().filter(ExecutionTiming::heartbeat).isPresent()) {
            return;
        }
        long now = clock.getAsLong();
        boolean transition = transition(latest, update);
        latest = update;
        if (update.state() != State.RUNNING && update.state() != State.INTERRUPTED) {
            resolvedThisRun++;
        }
        persistObservation(now, transition);
    }

    void observe(RunPreparation update) {
        if (update.timing().filter(ExecutionTiming::heartbeat).isPresent()) {
            return;
        }
        boolean transition = preparation == null || preparation.phase() != update.phase()
                || changedRead(preparation.read(), update.read());
        preparation = update;
        persistObservation(clock.getAsLong(), transition);
    }

    private void persistObservation(long now, boolean transition) {
        if (transition || now - lastWrite >= INTERVAL) {
            try {
                persist(now);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }

    private static boolean changedRead(java.util.Optional<ReadProgress> before, java.util.Optional<ReadProgress> after) {
        return !before.map(ReadProgress::purpose).equals(after.map(ReadProgress::purpose))
                || before.flatMap(old -> after.map(next -> next.bytesRead() < old.bytesRead())).orElse(false);
    }

    private static boolean transition(Update previous, Update update) {
        return previous == null || previous.index() != update.index() || previous.state() != update.state()
                || !previous.step().equals(update.step()) || !previous.attempt().equals(update.attempt())
                || !previous.attemptDetails().equals(update.attemptDetails())
                || changedRead(previous.fingerprint(), update.fingerprint());
    }

    void finish(Status terminal) throws IOException {
        status = terminal;
        persist(clock.getAsLong());
    }

    void failed(Exception failure) {
        reason = switch (failure) {
            case BatchStoreException stored -> stored.reason().name();
            case BatchActionException action -> action.reason().name();
            case IOException io -> BatchRecorder.issue(io);
            default -> null;
        };
        try {
            finish(failure instanceof InterruptedException || Thread.currentThread().isInterrupted()
                    ? Status.CANCELLED : Status.FAILED);
        } catch (IOException checkpointFailure) {
            failure.addSuppressed(checkpointFailure);
        }
    }

    private void persist(long now) throws IOException {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("format", "slimdeo-execution-checkpoint");
        fields.put("schema", 1);
        fields.put("status", status.name());
        fields.put("elapsed_ms", Duration.ofNanos(now - started).toMillis());
        fields.put("resolved_this_run", resolvedThisRun);
        if (rowCount > 0) {
            fields.put("row_count", rowCount);
        }
        if (reason != null) {
            fields.put("reason", reason);
        }
        if (preparation != null) {
            var beforeRow = new LinkedHashMap<String, Object>();
            beforeRow.put("phase", preparation.phase().name());
            preparation.read().ifPresent(read -> readFields(beforeRow, read));
            preparation.timing().ifPresent(timing -> timingFields(beforeRow, timing, false));
            fields.put("last_preparation", beforeRow);
        }
        if (latest != null) {
            fields.put("last_observation", observation(latest));
        }
        // Interrupted operations must still record their terminal state without clearing the caller's flag.
        boolean interrupted = Thread.interrupted();
        try {
            store.saveExecutionCheckpoint(new Snapshot(fields));
            lastWrite = now;
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static Map<String, Object> observation(Update update) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("row", update.index() + 1);
        fields.put("state", update.state().name());
        update.step().ifPresent(step -> fields.put("stage", step.name()));
        if (update.progress().isPresent() && Double.isFinite(update.progress().getAsDouble())) {
            fields.put("fraction", update.progress().getAsDouble());
        }
        if (update.attempt().isPresent()) {
            fields.put("attempt", update.attempt().getAsInt());
        }
        update.error().map(BatchRecorder::issue).ifPresent(issue -> fields.put("reason", issue));
        update.fingerprint().ifPresent(read -> readFields(fields, read));
        update.attemptDetails().ifPresent(details -> {
            fields.put("maximum_attempts", details.maximumAttempts());
            details.invocation().ifPresent(invocation -> {
                fields.put("encoder", invocation.encoder().nativeName());
                fields.put("setting_kind", invocation.encoder().settingName());
                if (invocation.qualitySetting().isPresent()) {
                    fields.put("setting", invocation.qualitySetting().getAsInt());
                }
            });
        });
        update.timing().ifPresent(timing -> timingFields(fields, timing, true));
        return Map.copyOf(fields);
    }

    private static void readFields(Map<String, Object> fields, ReadProgress read) {
        fields.put("read_purpose", read.purpose().name());
        fields.put("bytes", read.bytesRead());
        fields.put("total_bytes", read.expectedBytes());
        fields.put("read_elapsed_ms", read.elapsed().toMillis());
        if (read.bytesPerSecond().isPresent()) {
            fields.put("average_bps", Math.round(read.bytesPerSecond().getAsDouble()));
        }
    }

    private static void timingFields(Map<String, Object> fields, ExecutionTiming timing, boolean row) {
        fields.put("batch_ms", timing.batchElapsed().toMillis());
        if (row) {
            fields.put("row_ms", timing.rowElapsed().toMillis());
        }
        fields.put("stage_ms", timing.stageElapsed().toMillis());
        fields.put("since_change_ms", timing.sinceChange().toMillis());
        fields.put("activity", timing.activity().name());
        timing.operationEta().ifPresent(eta -> fields.put("operation_eta_ms", eta.toMillis()));
    }
}
