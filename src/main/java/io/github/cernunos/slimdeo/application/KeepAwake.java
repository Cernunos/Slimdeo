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
        try (var request = acquire(reason).orElse(null)) {
            checkInterrupted();
            status.accept(request == null ? Status.UNAVAILABLE : Status.ACTIVE);
            return work.run();
        } finally {
            status.accept(Status.INACTIVE);
        }
    }

    private Optional<SleepInhibitor.Request> acquire(String reason) throws InterruptedException {
        checkInterrupted();
        try {
            return inhibitor.acquire(reason);
        } catch (RuntimeException | LinkageError unavailable) {
            return Optional.empty();
        }
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("The operation was interrupted");
        }
    }
}
