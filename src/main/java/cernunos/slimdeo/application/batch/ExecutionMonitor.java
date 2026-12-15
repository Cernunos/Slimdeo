// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.ExecutionTiming.Activity;

/**
 * Shared, constant-space observation projection. A presentation adapter requests ticks using its own scheduler;
 * calls and delivery are serialized, so a heartbeat can never follow its row's terminal transition.
 * A heartbeat is not a new native measurement or a durable state transition.
 */
public final class ExecutionMonitor implements Consumer<Update>, AutoCloseable {
    private static final long HEARTBEAT = Duration.ofSeconds(2).toNanos();
    private static final long INACTIVITY = Duration.ofSeconds(10).toNanos();
    private final Consumer<Update> sink;
    private final LongSupplier clock;
    private final long batchStart;
    private final ProgressEstimate estimate = new ProgressEstimate();
    private Update latest;
    private long rowStart;
    private long stageStart;
    private long lastChange;
    private long lastDelivery;
    private boolean measured;
    private boolean closed;

    public ExecutionMonitor(Consumer<Update> sink) {
        this(sink, System::nanoTime);
    }

    ExecutionMonitor(Consumer<Update> sink, LongSupplier clock) {
        this.sink = sink;
        this.clock = clock;
        batchStart = clock.getAsLong();
    }

    @Override
    public synchronized void accept(Update update) {
        if (closed) {
            return;
        }
        long now = clock.getAsLong();
        if (update.state() != State.RUNNING) {
            terminal(update, now);
            return;
        }
        observe(update, now);
        deliver(update, now, false, activity(now));
    }

    private void observe(Update update, long now) {
        boolean newRow = latest == null || latest.index() != update.index();
        boolean newStage = newRow || !latest.step().equals(update.step());
        if (newRow) {
            rowStart = now;
        }
        if (newStage) {
            stageStart = now;
        }
        if (newStage || changedOperation(latest, update)) {
            estimate.reset();
            measured = update.progress().orElse(0) > 0 || bytes(update) > 0;
            lastChange = now;
        } else if (update.progress().orElse(-1) > latest.progress().orElse(-1) || bytes(update) > bytes(latest)) {
            measured = true;
            lastChange = now;
        }
        estimate.observe(update.progress(), now);
        latest = update;
    }

    private static boolean changedOperation(Update before, Update after) {
        return !before.attempt().equals(after.attempt())
                || !before.attemptDetails().equals(after.attemptDetails())
                || before.progress().isPresent() != after.progress().isPresent()
                || after.progress().orElse(-1) < before.progress().orElse(-1)
                || changedRead(before, after);
    }

    private static long bytes(Update update) {
        return update.fingerprint().map(value -> value.bytesRead()).orElse(0L);
    }

    private static boolean changedRead(Update before, Update after) {
        if (before.fingerprint().isPresent() != after.fingerprint().isPresent()) {
            return true;
        }
        return before.fingerprint().flatMap(old -> after.fingerprint().map(next ->
                old.expectedBytes() != next.expectedBytes() || next.elapsed().compareTo(old.elapsed()) < 0
                        || next.bytesRead() < old.bytesRead())).orElse(false);
    }

    private void terminal(Update update, long now) {
        if (latest != null && latest.index() == update.index()) {
            latest = null;
            estimate.reset();
            deliver(update, now, false, Activity.ENDED);
        } else {
            sink.accept(update);
        }
    }

    public synchronized void heartbeat() {
        long now = clock.getAsLong();
        if (!closed && latest != null && now - lastDelivery >= HEARTBEAT) {
            deliver(latest, now, true, activity(now));
        }
    }

    private Activity activity(long now) {
        if (now - lastChange >= INACTIVITY) {
            return Activity.NO_RECENT_PROGRESS;
        }
        return measured ? Activity.MEASURED : Activity.UNMEASURED;
    }

    private void deliver(Update update, long now, boolean heartbeat, Activity activity) {
        var eta = activity == Activity.MEASURED ? estimate.current(now) : Optional.<Duration>empty();
        var timing = new ExecutionTiming(Duration.ofNanos(now - batchStart), Duration.ofNanos(now - rowStart),
                Duration.ofNanos(now - stageStart), Duration.ofNanos(now - lastChange), activity, eta, heartbeat);
        lastDelivery = now;
        sink.accept(update.withTiming(timing));
    }

    @Override
    public synchronized void close() {
        closed = true;
        latest = null;
    }
}
