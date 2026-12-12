// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.power;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledOnOs(OS.WINDOWS)
@Timeout(20)
class WindowsPowerNotificationsTest {
    private static final int SUSPEND = 0x4;
    private static final int RESUME_USER_ACTIVITY = 0x7;
    private static final int RESUME_AUTOMATIC = 0x12;

    @Test
    void registersAndDeliversOnceThroughTheNativeCallback() throws Throwable {
        var oldInvocations = new AtomicInteger();
        var oldDelivery = new CountDownLatch(1);
        var dispatcher = new AtomicReference<Thread>();
        try (var old = register(() -> {
            dispatcher.set(Thread.currentThread());
            oldInvocations.incrementAndGet();
            oldDelivery.countDown();
        })) {
            // Only the callback invocation is synthetic. Registration and unregistration use PowrProf.
            send(old, RESUME_AUTOMATIC);
            send(old, RESUME_AUTOMATIC);
            send(old, SUSPEND);
            assertTrue(oldDelivery.await(5, TimeUnit.SECONDS));
            assertNotSame(Thread.currentThread(), dispatcher.get(), "Do not run the listener on the callback thread");
            assertTrue(dispatcher.get().isDaemon());
            assertEquals(0, old.unregister(), "PowerUnregisterSuspendResumeNotification");

            var nextInvocations = new AtomicInteger();
            var nextDelivery = new CountDownLatch(1);
            var barrierDelivery = new CountDownLatch(1);
            try (var next = register(() -> {
                nextInvocations.incrementAndGet();
                nextDelivery.countDown();
            }); var barrier = register(barrierDelivery::countDown)) {
                assertNotEquals(old.context().address(), next.context().address());
                send(old, RESUME_AUTOMATIC);
                send(next, RESUME_USER_ACTIVITY);
                send(barrier, SUSPEND);
                assertTrue(barrierDelivery.await(5, TimeUnit.SECONDS));
                assertEquals(1, oldInvocations.get(), "Late notifications must not reach a closed listener");
                assertEquals(0, nextInvocations.get(), "User activity after resume must not end a fresh request");
                send(next, SUSPEND);
                assertTrue(nextDelivery.await(5, TimeUnit.SECONDS));
                assertEquals(1, nextInvocations.get());
                assertEquals(0, next.unregister(), "PowerUnregisterSuspendResumeNotification");
                assertEquals(0, barrier.unregister(), "PowerUnregisterSuspendResumeNotification");
            }
        }
        System.out.println("Win32 notification registrations and unregistrations accepted; synthetic callback delivered once");
    }

    @Test
    void closingAnOperationDropsAnInvalidationAlreadyQueuedForIt() throws Throwable {
        var dispatcherEntered = new CountDownLatch(1);
        var releaseDispatcher = new CountDownLatch(1);
        var cancelledInvocations = new AtomicInteger();
        var nextDelivery = new CountDownLatch(1);
        try (var blocker = register(() -> {
            dispatcherEntered.countDown();
            try {
                releaseDispatcher.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }); var cancelled = register(cancelledInvocations::incrementAndGet);
             var next = register(nextDelivery::countDown)) {
            try {
                send(blocker, SUSPEND);
                assertTrue(dispatcherEntered.await(5, TimeUnit.SECONDS));
                send(cancelled, SUSPEND);
                send(cancelled, RESUME_AUTOMATIC);
                assertEquals(0, cancelled.unregister());
                send(cancelled, RESUME_AUTOMATIC);
                send(next, SUSPEND);
            } finally {
                releaseDispatcher.countDown();
            }
            assertTrue(nextDelivery.await(5, TimeUnit.SECONDS));
            assertEquals(0, cancelledInvocations.get());
        }
        System.out.println("Closed Win32 notification registration discarded its queued synthetic notification");
    }

    private static WindowsPowerNotifications.Registration register(Runnable listener) {
        return WindowsPowerNotifications.register(listener)
                .orElseThrow(() -> new AssertionError("PowerRegisterSuspendResumeNotification was not accepted"));
    }

    private static void send(WindowsPowerNotifications.Registration registration, int type) throws Throwable {
        var callback = Linker.nativeLinker().downcallHandle(registration.callback(),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
        assertEquals(0, (int) callback.invokeExact(registration.context(), type, MemorySegment.NULL));
    }
}
