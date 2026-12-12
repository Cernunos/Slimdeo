// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.power;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import io.github.cernunos.slimdeo.application.SleepInhibitor;
import io.github.cernunos.slimdeo.infrastructure.power.WindowsPowerNotifications.Subscription;

import static java.lang.foreign.MemoryLayout.PathElement.groupElement;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/** Win32 power request for automatic sleep on a 64-bit Windows desktop. */
public final class WindowsSleepInhibitor implements SleepInhibitor {
    private static final int POWER_REQUEST_CONTEXT_VERSION = 0;
    private static final int POWER_REQUEST_CONTEXT_SIMPLE_STRING = 1;
    private static final int POWER_REQUEST_SYSTEM_REQUIRED = 1;
    private static final long INVALID_HANDLE = -1;

    // The Detailed variant sizes the union even when only SimpleReasonString is populated.
    private static final MemoryLayout REASON_CONTEXT = MemoryLayout.structLayout(
            JAVA_INT.withName("version"),
            JAVA_INT.withName("flags"),
            MemoryLayout.unionLayout(ADDRESS, MemoryLayout.structLayout(ADDRESS, JAVA_INT, JAVA_INT, ADDRESS))
                    .withName("reason"));
    private static final System.Logger LOG = System.getLogger(WindowsSleepInhibitor.class.getName());
    private final Function<Runnable, Optional<Subscription>> subscribe;

    public WindowsSleepInhibitor() {
        this(WindowsPowerNotifications::subscribe);
    }

    WindowsSleepInhibitor(Function<Runnable, Optional<Subscription>> subscribe) {
        this.subscribe = subscribe;
    }

    @Override
    public Optional<Request> acquire(String reason) throws InterruptedException {
        return acquire(reason, () -> { });
    }

    @Override
    public Optional<Request> acquire(String reason, Runnable invalidated) throws InterruptedException {
        checkInterrupted();
        var api = Bindings.API.orElse(null);
        if (api == null) {
            return Optional.empty();
        }
        var state = new PowerRequestLifetime(invalidated);
        var subscription = subscribe.apply(state::invalidate).orElse(null);
        if (subscription == null) {
            return Optional.empty();
        }
        var request = new ObservedRequest(state, subscription);
        boolean transferred = false;
        try {
            checkInterrupted();
            boolean accepted = state.start(api, reason);
            checkInterrupted();
            transferred = accepted;
            return accepted ? Optional.of(request) : Optional.empty();
        } finally {
            if (!transferred) {
                request.close();
            }
        }
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Sleep request cancelled");
        }
    }

    private record ObservedRequest(PowerRequestLifetime state, Subscription subscription) implements Request {
        @Override
        public void close() {
            try {
                state.stop();
            } finally {
                subscription.close();
            }
        }
    }

    private static final class PowerRequestLifetime {
        private final Runnable invalidated;
        private Request power;
        private boolean stopped;

        private PowerRequestLifetime(Runnable invalidated) {
            this.invalidated = invalidated;
        }

        private synchronized boolean start(PowerApi api, String reason) {
            if (stopped) {
                return false;
            }
            power = api.acquire(reason).orElse(null);
            return power != null;
        }

        private synchronized void invalidate() {
            if (!stopped) {
                try {
                    invalidated.run();
                } finally {
                    stop();
                }
            }
        }

        private synchronized void stop() {
            stopped = true;
            if (power != null) {
                var previous = power;
                power = null;
                previous.close();
            }
        }
    }

    private static final class Bindings {
        private static final Optional<PowerApi> API = load();

        private static Optional<PowerApi> load() {
            if (ADDRESS.byteSize() != Long.BYTES || !System.getProperty("os.name").startsWith("Windows")) {
                return Optional.empty();
            }
            try {
                var linker = Linker.nativeLinker();
                var kernel = SymbolLookup.libraryLookup("Kernel32.dll", Arena.global());
                var changeRequest = FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT);
                return Optional.of(new PowerApi(
                        linker.downcallHandle(kernel.findOrThrow("PowerCreateRequest"),
                                FunctionDescriptor.of(ADDRESS, ADDRESS)),
                        linker.downcallHandle(kernel.findOrThrow("PowerSetRequest"), changeRequest),
                        linker.downcallHandle(kernel.findOrThrow("PowerClearRequest"), changeRequest),
                        linker.downcallHandle(kernel.findOrThrow("CloseHandle"),
                                FunctionDescriptor.of(JAVA_INT, ADDRESS))));
            } catch (RuntimeException | LinkageError unavailable) {
                LOG.log(System.Logger.Level.DEBUG, "Windows power request API unavailable", unavailable);
                return Optional.empty();
            }
        }
    }

    private record PowerApi(MethodHandle createRequest, MethodHandle setRequest, MethodHandle clearRequest,
                            MethodHandle closeHandle) {
        private Optional<Request> acquire(String reason) {
            try (var arena = Arena.ofConfined()) {
                var context = arena.allocate(REASON_CONTEXT);
                context.set(JAVA_INT, REASON_CONTEXT.byteOffset(groupElement("version")), POWER_REQUEST_CONTEXT_VERSION);
                context.set(JAVA_INT, REASON_CONTEXT.byteOffset(groupElement("flags")),
                        POWER_REQUEST_CONTEXT_SIMPLE_STRING);
                context.set(ADDRESS, REASON_CONTEXT.byteOffset(groupElement("reason")),
                        arena.allocateFrom(reason, StandardCharsets.UTF_16LE));
                var handle = (MemorySegment) createRequest.invokeExact(context);
                if (handle.address() == INVALID_HANDLE || handle.address() == 0) {
                    return Optional.empty();
                }

                boolean accepted = false;
                try {
                    Optional<Request> request = Optional.of(new WindowsRequest(this, handle));
                    accepted = (int) setRequest.invokeExact(handle, POWER_REQUEST_SYSTEM_REQUIRED) != 0;
                    return accepted ? request : Optional.empty();
                } finally {
                    if (!accepted) {
                        close(handle);
                    }
                }
            } catch (Throwable unavailable) {
                logFailure("Windows power request could not be opened", unavailable);
                return Optional.empty();
            }
        }

        private void release(MemorySegment handle) {
            try {
                // Manual sleep may have cleared the request. Close the handle in either case.
                int ignored = (int) clearRequest.invokeExact(handle, POWER_REQUEST_SYSTEM_REQUIRED);
            } catch (Throwable failure) {
                logFailure("Windows power request could not be cleared", failure);
            } finally {
                close(handle);
            }
        }

        private void close(MemorySegment handle) {
            try {
                if ((int) closeHandle.invokeExact(handle) == 0) {
                    LOG.log(System.Logger.Level.DEBUG, "Windows power request handle could not be closed");
                }
            } catch (Throwable failure) {
                logFailure("Windows power request handle could not be closed", failure);
            }
        }
    }

    private static void logFailure(String message, Throwable failure) {
        if (failure instanceof Error error && !(error instanceof LinkageError)) {
            throw error;
        }
        LOG.log(System.Logger.Level.DEBUG, message, failure);
    }

    private static final class WindowsRequest implements Request {
        private final PowerApi api;
        private final MemorySegment handle;
        private final AtomicBoolean closed = new AtomicBoolean();

        private WindowsRequest(PowerApi api, MemorySegment handle) {
            this.api = api;
            this.handle = handle;
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                api.release(handle);
            }
        }
    }
}
