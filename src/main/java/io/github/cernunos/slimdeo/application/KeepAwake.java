// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/** Owns a sleep request for the lifetime of a single worker operation, including its cleanup. */
public final class KeepAwake {
    public enum Status { INACTIVE, ACTIVE, UNAVAILABLE }

    @FunctionalInterface
    public interface Work<T> {
        T run() throws Exception;
    }

    private final SleepInhibitor inhibitor;

    public KeepAwake(SleepInhibitor inhibitor) {
        this.inhibitor = Objects.requireNonNull(inhibitor);
    }

    public <T> T during(boolean enabled, String reason, Work<T> work, Consumer<Status> status) throws Exception {
        if (!enabled) {
            return work.run();
        }
        var operation = new OperationStatus(status);
        try (var request = acquire(reason, operation::invalidate).orElse(null)) {
            return operation.run(request != null, work);
        } finally {
            operation.finish();
        }
    }

    private Optional<SleepInhibitor.Request> acquire(String reason, Runnable invalidated) throws InterruptedException {
        checkInterrupted();
        try {
            return inhibitor.acquire(reason, invalidated);
        } catch (RuntimeException | LinkageError unavailable) {
            return Optional.empty();
        }
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("The operation was interrupted");
        }
    }

    /** Orders the worker's status updates and desktop callbacks for one operation. */
    private static final class OperationStatus {
        private final Consumer<Status> observer;
        private Status current = Status.INACTIVE;
        private boolean invalidated;
        private boolean ending;

        private OperationStatus(Consumer<Status> observer) {
            this.observer = observer;
        }

        private <T> T run(boolean accepted, Work<T> work) throws Exception {
            try {
                checkInterrupted();
                start(accepted);
                return work.run();
            } finally {
                stopObserving();
            }
        }

        private synchronized void start(boolean accepted) {
            publish(accepted && !invalidated ? Status.ACTIVE : Status.UNAVAILABLE);
        }

        private synchronized void invalidate() {
            invalidated = true;
            if (!ending && current == Status.ACTIVE) {
                publish(Status.UNAVAILABLE);
            }
        }

        private synchronized void stopObserving() {
            ending = true;
        }

        private synchronized void finish() {
            publish(Status.INACTIVE);
        }

        private void publish(Status status) {
            current = status;
            observer.accept(status);
        }
    }
}
