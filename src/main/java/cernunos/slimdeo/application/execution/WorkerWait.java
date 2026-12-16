// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.execution;

import java.time.Duration;
import java.util.Optional;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * An operation actually entered by the observed worker, not a diagnosis of the underlying storage or process.
 * One volatile slot per run; observers never poll the filesystem, process or worker stack.
 */
public final class WorkerWait {
    public enum Kind { FILE_METADATA, FILE_OPEN, FILE_READ, NATIVE_PROCESS }

    public record Pending(Kind kind, Duration elapsed) {
        public Pending {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(elapsed);
            if (elapsed.isNegative()) {
                throw new IllegalArgumentException("Negative pending operation duration");
            }
        }
    }

    private record Entered(Kind kind, long started) { }

    @FunctionalInterface
    public interface Operation<T, E extends Exception> {
        T run() throws E;
    }

    @FunctionalInterface
    public interface Binding extends AutoCloseable {
        @Override
        void close();
    }

    private static final ThreadLocal<WorkerWait> CURRENT = new ThreadLocal<>();
    private final LongSupplier clock;
    private volatile Entered entered;

    public WorkerWait(LongSupplier clock) {
        this.clock = clock;
    }

    /** Bind only on the owned worker; restore the previous context even after interruption or failure. */
    public Binding bind() {
        var previous = CURRENT.get();
        CURRENT.set(this);
        return () -> {
            entered = null;
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        };
    }

    public <T, E extends Exception> T work(Operation<T, E> operation) throws E {
        try (var binding = bind()) {
            return operation.run();
        }
    }

    public static <T, E extends Exception> T during(Kind kind, Operation<T, E> operation) throws E {
        var current = CURRENT.get();
        if (current == null) {
            return operation.run();
        }
        var previous = current.entered;
        current.entered = new Entered(kind, current.clock.getAsLong());
        try {
            return operation.run();
        } finally {
            current.entered = previous;
        }
    }

    /** A sampled operation and its own elapsed time; never use the age of the last progress change for this. */
    public Optional<Pending> pending(long now) {
        var current = entered;
        return current == null || now - current.started() < 0 ? Optional.empty()
                : Optional.of(new Pending(current.kind(), Duration.ofNanos(now - current.started())));
    }
}
