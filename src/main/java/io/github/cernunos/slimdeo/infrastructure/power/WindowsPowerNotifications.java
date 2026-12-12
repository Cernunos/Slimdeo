// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.power;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/** Observes the Windows power events that can end the current operation's system power request. */
final class WindowsPowerNotifications {
    private static final int DEVICE_NOTIFY_CALLBACK = 2;
    private static final int PBT_APMSUSPEND = 0x4;
    private static final int PBT_APMRESUMEAUTOMATIC = 0x12;
    private static final int ERROR_SUCCESS = 0;
    private static final int ERROR_GEN_FAILURE = 31;
    private static final System.Logger LOG = System.getLogger(WindowsPowerNotifications.class.getName());

    private static final AtomicLong NEXT_TOKEN = new AtomicLong();
    private static final ConcurrentHashMap<Long, Invalidation> SUBSCRIPTIONS = new ConcurrentHashMap<>();
    private static final ExecutorService DISPATCHER = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("slimdeo-windows-power-notifications").factory());

    private WindowsPowerNotifications() {
    }

    static Optional<Subscription> subscribe(Runnable invalidate) {
        return register(invalidate).map(registration -> registration);
    }

    static Optional<Registration> register(Runnable invalidate) {
        Objects.requireNonNull(invalidate);
        return Bindings.API.flatMap(api -> api.register(invalidate));
    }

    // Called by PowrProf. Queue the notification and return without calling any power management API here.
    static int onPowerEvent(MemorySegment context, int type, MemorySegment unusedSetting) {
        try {
            // PBT_APMRESUMESUSPEND is sent later, when the user interacts after an automatic resume.
            // A new operation started after that resume must keep its own request.
            if (type == PBT_APMSUSPEND || type == PBT_APMRESUMEAUTOMATIC) {
                var invalidation = SUBSCRIPTIONS.get(context.address());
                if (invalidation != null) {
                    invalidation.queue();
                }
            }
            return ERROR_SUCCESS;
        } catch (Throwable failure) {
            // An exception escaping an FFM upcall would terminate the JVM.
            return ERROR_GEN_FAILURE;
        }
    }

    private static final class Bindings {
        private static final Optional<NativeApi> API = load();

        private static Optional<NativeApi> load() {
            if (ADDRESS.byteSize() != Long.BYTES || !System.getProperty("os.name").startsWith("Windows")) {
                return Optional.empty();
            }
            try {
                var linker = Linker.nativeLinker();
                var library = SymbolLookup.libraryLookup("PowrProf.dll", Arena.global());
                var register = linker.downcallHandle(library.findOrThrow("PowerRegisterSuspendResumeNotification"),
                        FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, ADDRESS));
                var unregister = linker.downcallHandle(library.findOrThrow("PowerUnregisterSuspendResumeNotification"),
                        FunctionDescriptor.of(JAVA_INT, ADDRESS));
                var target = MethodHandles.lookup().findStatic(WindowsPowerNotifications.class, "onPowerEvent",
                        MethodType.methodType(int.class, MemorySegment.class, int.class, MemorySegment.class));
                // Windows does not promise that unregistration waits for every callback already in flight.
                // Keep one entry point for the process. Each notification carries only an opaque token.
                var callback = linker.upcallStub(target, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS),
                        Arena.global());
                return Optional.of(new NativeApi(register, unregister, callback));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                LOG.log(System.Logger.Level.DEBUG, "Windows power notifications are unavailable", unavailable);
                return Optional.empty();
            }
        }
    }

    private record NativeApi(MethodHandle register, MethodHandle unregister, MemorySegment callback) {
        private static final MemoryLayout SUBSCRIBE_PARAMETERS = MemoryLayout.structLayout(ADDRESS, ADDRESS);

        private Optional<Registration> register(Runnable listener) {
            long token = NEXT_TOKEN.incrementAndGet();
            var invalidation = new Invalidation(listener);
            SUBSCRIPTIONS.put(token, invalidation);
            boolean accepted = false;
            try (var arena = Arena.ofConfined()) {
                var parameters = arena.allocate(SUBSCRIBE_PARAMETERS);
                parameters.setAtIndex(ADDRESS, 0, callback);
                parameters.setAtIndex(ADDRESS, 1, MemorySegment.ofAddress(token));
                var registration = arena.allocate(ADDRESS);
                int result = (int) register.invokeExact(DEVICE_NOTIFY_CALLBACK, parameters, registration);
                if (result != ERROR_SUCCESS) {
                    LOG.log(System.Logger.Level.DEBUG, "Windows power notification registration failed: " + result);
                    return Optional.empty();
                }
                var handle = registration.get(ADDRESS, 0);
                if (handle.equals(MemorySegment.NULL)) {
                    LOG.log(System.Logger.Level.DEBUG, "Windows power notification registration returned no handle");
                    return Optional.empty();
                }
                var subscription = new Registration(this, token, handle, invalidation);
                accepted = true;
                return Optional.of(subscription);
            } catch (Throwable unavailable) {
                logFailure("Windows power notification registration could not be opened", unavailable);
                return Optional.empty();
            } finally {
                if (!accepted) {
                    invalidation.discard();
                    SUBSCRIPTIONS.remove(token);
                }
            }
        }

        private int unregister(MemorySegment handle) {
            try {
                return (int) unregister.invokeExact(handle);
            } catch (Throwable failure) {
                logFailure("Windows power notification registration could not be closed", failure);
                return ERROR_GEN_FAILURE;
            }
        }
    }

    private static void logFailure(String message, Throwable failure) {
        if (failure instanceof Error error && !(error instanceof LinkageError)) {
            throw error;
        }
        LOG.log(System.Logger.Level.DEBUG, message, failure);
    }

    private static final class Invalidation {
        private final AtomicBoolean queued = new AtomicBoolean();
        private final AtomicReference<Runnable> listener;

        private Invalidation(Runnable listener) {
            this.listener = new AtomicReference<>(listener);
        }

        private void queue() {
            if (queued.compareAndSet(false, true)) {
                DISPATCHER.execute(() -> {
                    var pending = listener.getAndSet(null);
                    if (pending != null) {
                        pending.run();
                    }
                });
            }
        }

        private void discard() {
            listener.set(null);
        }
    }

    @FunctionalInterface
    interface Subscription extends AutoCloseable {
        @Override
        void close();
    }

    static final class Registration implements Subscription {
        private final NativeApi api;
        private final long token;
        private final MemorySegment handle;
        private final Invalidation invalidation;
        private final AtomicBoolean closed = new AtomicBoolean();

        private Registration(NativeApi api, long token, MemorySegment handle, Invalidation invalidation) {
            this.api = api;
            this.token = token;
            this.handle = handle;
            this.invalidation = invalidation;
        }

        MemorySegment context() {
            return MemorySegment.ofAddress(token);
        }

        MemorySegment callback() {
            return api.callback();
        }

        int unregister() {
            if (closed.compareAndSet(false, true)) {
                invalidation.discard();
                SUBSCRIPTIONS.remove(token);
                return api.unregister(handle);
            }
            return ERROR_SUCCESS;
        }

        @Override
        public void close() {
            int result = unregister();
            if (result != ERROR_SUCCESS) {
                LOG.log(System.Logger.Level.DEBUG, "Windows power notification unregistration failed: " + result);
            }
        }
    }
}
