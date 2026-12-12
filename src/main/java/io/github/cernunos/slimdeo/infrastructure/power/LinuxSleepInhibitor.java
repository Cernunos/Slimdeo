// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.power;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import io.github.cernunos.slimdeo.application.SleepInhibitor;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/** Suspends GNOME's inactivity handling through a D-Bus connection owned by the JVM. */
public final class LinuxSleepInhibitor implements SleepInhibitor {
    private static final String APP_ID = "io.github.cernunos.slimdeo";
    private static final String GNOME_MANAGER = "org.gnome.SessionManager";
    private static final int INHIBIT_IDLE = 8;
    private static final int TIMEOUT_MS = 1500;

    @Override
    public Optional<Request> acquire(String reason) throws InterruptedException {
        checkInterrupted();
        var address = System.getenv("DBUS_SESSION_BUS_ADDRESS");
        if (address == null || !address.startsWith("unix:") || reason.isBlank() || reason.indexOf('\0') >= 0
                || !Arrays.stream(address.split(";")).allMatch(part -> part.startsWith("unix:"))) {
            return Optional.empty();
        }
        var api = NativeLibrary.API;
        if (api == null) {
            return Optional.empty();
        }
        var connection = api.connectAndInhibit(address, reason);
        if (Thread.interrupted()) {
            api.disconnect(connection);
            throw new InterruptedException();
        }
        return isNull(connection) ? Optional.empty() : Optional.of(new GnomeRequest(api, connection));
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
    }

    private static boolean isNull(MemorySegment pointer) {
        return pointer.address() == 0;
    }

    private static final class GnomeRequest implements Request {
        private final GnomeBus api;
        private final AtomicReference<MemorySegment> connection;

        private GnomeRequest(GnomeBus api, MemorySegment connection) {
            this.api = api;
            this.connection = new AtomicReference<>(connection);
        }

        @Override
        public void close() {
            api.disconnect(connection.getAndSet(MemorySegment.NULL));
        }
    }

    private static final class NativeLibrary {
        private static final GnomeBus API = load();

        private static GnomeBus load() {
            try {
                return new GnomeBus();
            } catch (RuntimeException | LinkageError unavailable) {
                return null;
            }
        }
    }

    private static final class GnomeBus {
        // G_DBUS_CONNECTION_FLAGS_AUTHENTICATION_CLIENT | G_DBUS_CONNECTION_FLAGS_MESSAGE_BUS_CONNECTION
        private static final int BUS_CONNECTION = 1 | (1 << 3);
        private static final int NO_AUTO_START = 1;
        private static final Linker LINKER = Linker.nativeLinker();
        private static final ScheduledThreadPoolExecutor DEADLINES = deadlines();

        private final SymbolLookup gio = SymbolLookup.libraryLookup("libgio-2.0.so.0", Arena.global());
        private final MethodHandle connect = link("g_dbus_connection_new_for_address_sync", ADDRESS,
                ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS);
        private final MethodHandle exitOnClose = linkVoid("g_dbus_connection_set_exit_on_close", ADDRESS, JAVA_INT);
        private final MethodHandle close = link("g_dbus_connection_close_sync", JAVA_INT, ADDRESS, ADDRESS, ADDRESS);
        private final MethodHandle call = link("g_dbus_connection_call_sync", ADDRESS,
                ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS);
        private final MethodHandle stringVariant = link("g_variant_new_string", ADDRESS, ADDRESS);
        private final MethodHandle uintVariant = link("g_variant_new_uint32", ADDRESS, JAVA_INT);
        private final MethodHandle tupleVariant = link("g_variant_new_tuple", ADDRESS, ADDRESS, JAVA_LONG);
        private final MethodHandle variantType = link("g_variant_type_new", ADDRESS, ADDRESS);
        private final MethodHandle freeVariantType = linkVoid("g_variant_type_free", ADDRESS);
        private final MethodHandle unrefVariant = linkVoid("g_variant_unref", ADDRESS);
        private final MethodHandle unrefObject = linkVoid("g_object_unref", ADDRESS);
        private final MethodHandle cancellableNew = link("g_cancellable_new", ADDRESS);
        private final MethodHandle cancel = linkVoid("g_cancellable_cancel", ADDRESS);

        private MemorySegment connectAndInhibit(String address, String reason) {
            try (var arena = Arena.ofConfined(); var deadline = new Deadline(this)) {
                var connection = (MemorySegment) connect.invokeExact(arena.allocateFrom(address), BUS_CONNECTION,
                        MemorySegment.NULL, deadline.pointer, MemorySegment.NULL);
                if (isNull(connection)) {
                    return MemorySegment.NULL;
                }
                boolean accepted = false;
                try {
                    exitOnClose.invokeExact(connection, 0);
                    accepted = inhibit(arena, connection, reason, deadline.pointer);
                    return accepted ? connection : MemorySegment.NULL;
                } finally {
                    if (!accepted) {
                        disconnect(connection);
                    }
                }
            } catch (Throwable failure) {
                ignoreNativeFailure(failure);
                return MemorySegment.NULL;
            }
        }

        private boolean inhibit(Arena arena, MemorySegment connection, String reason, MemorySegment cancellable)
                throws Throwable {
            var manager = arena.allocateFrom(GNOME_MANAGER);
            var path = arena.allocateFrom("/org/gnome/SessionManager");
            var method = arena.allocateFrom("Inhibit");
            var resultType = (MemorySegment) variantType.invokeExact(arena.allocateFrom("(u)"));
            try {
                var fields = arena.allocate(ADDRESS, 4L);
                fields.setAtIndex(ADDRESS, 0, (MemorySegment) stringVariant.invokeExact(arena.allocateFrom(APP_ID)));
                fields.setAtIndex(ADDRESS, 1, (MemorySegment) uintVariant.invokeExact(0));
                fields.setAtIndex(ADDRESS, 2, (MemorySegment) stringVariant.invokeExact(arena.allocateFrom(reason)));
                fields.setAtIndex(ADDRESS, 3, (MemorySegment) uintVariant.invokeExact(INHIBIT_IDLE));
                var args = (MemorySegment) tupleVariant.invokeExact(fields, 4L);
                var reply = (MemorySegment) call.invokeExact(connection, manager, path, manager, method, args,
                        resultType, NO_AUTO_START, TIMEOUT_MS, cancellable, MemorySegment.NULL);
                if (isNull(reply)) {
                    return false;
                }
                unrefVariant.invokeExact(reply);
                return true;
            } finally {
                freeVariantType.invokeExact(resultType);
            }
        }

        private void disconnect(MemorySegment connection) {
            if (isNull(connection)) {
                return;
            }
            // GNOME drops every inhibition from this unique sender when the connection vanishes.
            try {
                try {
                    close.invoke(connection, MemorySegment.NULL, MemorySegment.NULL);
                } finally {
                    unrefObject.invokeExact(connection);
                }
            } catch (Throwable failure) {
                ignoreNativeFailure(failure);
            }
        }

        private MethodHandle link(String name, MemoryLayout result, MemoryLayout... arguments) {
            return LINKER.downcallHandle(gio.find(name).orElseThrow(), FunctionDescriptor.of(result, arguments));
        }

        private MethodHandle linkVoid(String name, MemoryLayout... arguments) {
            return LINKER.downcallHandle(gio.find(name).orElseThrow(), FunctionDescriptor.ofVoid(arguments));
        }

        private static void ignoreNativeFailure(Throwable failure) {
            if (failure instanceof Error error && !(error instanceof LinkageError)) {
                throw error;
            }
        }

        private static ScheduledThreadPoolExecutor deadlines() {
            var executor = new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().daemon().name("slimdeo-gnome-bus").factory());
            executor.setRemoveOnCancelPolicy(true);
            return executor;
        }
    }

    /** Bounds authentication as well as the method call while keeping the native reference valid. */
    private static final class Deadline implements AutoCloseable {
        private final GnomeBus api;
        private final ScheduledFuture<?> timer;
        private MemorySegment pointer;

        private Deadline(GnomeBus api) throws Throwable {
            this.api = api;
            pointer = (MemorySegment) api.cancellableNew.invokeExact();
            timer = GnomeBus.DEADLINES.schedule(this::cancel, TIMEOUT_MS, TimeUnit.MILLISECONDS);
        }

        private synchronized void cancel() {
            if (!isNull(pointer)) {
                try {
                    api.cancel.invokeExact(pointer);
                } catch (Throwable failure) {
                    GnomeBus.ignoreNativeFailure(failure);
                }
            }
        }

        @Override
        public synchronized void close() {
            timer.cancel(false);
            try {
                api.unrefObject.invokeExact(pointer);
            } catch (Throwable failure) {
                GnomeBus.ignoreNativeFailure(failure);
            } finally {
                pointer = MemorySegment.NULL;
            }
        }
    }
}
