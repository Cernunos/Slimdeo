// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.time.Duration;
import java.util.Optional;
import java.util.OptionalDouble;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.execution.WorkerWait;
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
    private final Consumer<RunPreparation> preparationSink;
    private final LongSupplier clock;
    private final long batchStart;
    private final ProgressEstimate estimate = new ProgressEstimate();
    private final WorkerWait wait;
    private Update latest;
    private RunPreparation preparation;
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
        this(sink, ignored -> { }, clock);
    }

    ExecutionMonitor(Consumer<Update> sink, Consumer<RunPreparation> preparationSink, LongSupplier clock) {
        this.sink = sink;
        this.preparationSink = preparationSink;
        this.clock = clock;
        wait = new WorkerWait(clock);
        batchStart = clock.getAsLong();
    }

    WorkerWait.Binding bindWorker() {
        return wait.bind();
    }

    <T, E extends Exception> T observeWork(WorkerWait.Operation<T, E> work) throws E {
        return wait.work(work);
    }

    @Override
    public synchronized void accept(Update update) {
        if (closed) {
            return;
        }
        preparation = null;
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
        observeMeasurement(newStage || changedOperation(latest, update), update.progress(),
                newStage ? OptionalDouble.empty() : latest.progress(), bytes(update.fingerprint()),
                newStage ? 0 : bytes(latest.fingerprint()), now);
        latest = update;
    }

    synchronized void prepare(RunPreparation update) {
        if (closed) {
            return;
        }
        long now = clock.getAsLong();
        boolean newStage = preparation == null || preparation.phase() != update.phase();
        if (newStage) {
            stageStart = now;
        }
        // A count is measured activity, but heterogeneous inputs do not justify a time estimate.
        observeMeasurement(newStage || changedRead(preparation.read(), update.read()), readFraction(update),
                newStage ? OptionalDouble.empty() : readFraction(preparation), update.measuredUnits(),
                newStage ? 0 : preparation.measuredUnits(), now);
        preparation = update;
        deliverPreparation(now, false);
    }

    synchronized void prepared() {
        preparation = null;
        estimate.reset();
    }

    /** Draft analysis has its own results, not conversion publication states. */
    synchronized void endRow() {
        latest = null;
        estimate.reset();
    }

    private void observeMeasurement(boolean reset, OptionalDouble fraction, OptionalDouble before,
                                    long bytes, long previousBytes, long now) {
        if (reset) {
            estimate.reset();
            measured = fraction.orElse(0) > 0 || bytes > 0;
            lastChange = now;
        } else if (fraction.orElse(-1) > before.orElse(-1) || bytes > previousBytes) {
            measured = true;
            lastChange = now;
        }
        estimate.observe(fraction, now);
    }

    private static boolean changedOperation(Update before, Update after) {
        return !before.attempt().equals(after.attempt())
                || !before.attemptDetails().equals(after.attemptDetails())
                || before.progress().isPresent() != after.progress().isPresent()
                || after.progress().orElse(-1) < before.progress().orElse(-1)
                || changedRead(before.fingerprint(), after.fingerprint());
    }

    private static OptionalDouble readFraction(RunPreparation preparation) {
        return preparation.read().map(ReadProgress::fraction).orElseGet(OptionalDouble::empty);
    }

    private static long bytes(Optional<ReadProgress> read) {
        return read.map(ReadProgress::bytesRead).orElse(0L);
    }

    private static boolean changedRead(Optional<ReadProgress> before, Optional<ReadProgress> after) {
        if (before.isPresent() != after.isPresent()) {
            return true;
        }
        return before.flatMap(old -> after.map(next ->
                old.purpose() != next.purpose() || old.expectedBytes() != next.expectedBytes()
                        || next.elapsed().compareTo(old.elapsed()) < 0 || next.bytesRead() < old.bytesRead())).orElse(false);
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
        if (closed || now - lastDelivery < HEARTBEAT) {
            return;
        }
        if (latest != null) {
            deliver(latest, now, true, activity(now));
        } else if (preparation != null) {
            deliverPreparation(now, true);
        }
    }

    private Activity activity(long now) {
        if (now - lastChange >= INACTIVITY) {
            return Activity.NO_RECENT_PROGRESS;
        }
        return measured ? Activity.MEASURED : Activity.UNMEASURED;
    }

    private void deliver(Update update, long now, boolean heartbeat, Activity activity) {
        sink.accept(update.withTiming(timing(now, heartbeat, activity, true)));
    }

    private void deliverPreparation(long now, boolean heartbeat) {
        preparationSink.accept(preparation.withTiming(timing(now, heartbeat, activity(now), false)));
    }

    private ExecutionTiming timing(long now, boolean heartbeat, Activity activity, boolean row) {
        var eta = activity == Activity.MEASURED ? estimate.current(now) : Optional.<Duration>empty();
        lastDelivery = now;
        return new ExecutionTiming(Duration.ofNanos(now - batchStart),
                row ? Duration.ofNanos(now - rowStart) : Duration.ZERO,
                Duration.ofNanos(now - stageStart), Duration.ofNanos(now - lastChange), activity, eta, heartbeat,
                heartbeat && activity == Activity.NO_RECENT_PROGRESS ? wait.pending(now) : Optional.empty());
    }

    @Override
    public synchronized void close() {
        closed = true;
        latest = null;
        preparation = null;
    }
}
