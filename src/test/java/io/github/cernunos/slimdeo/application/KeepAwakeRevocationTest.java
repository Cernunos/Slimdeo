// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import io.github.cernunos.slimdeo.application.KeepAwake.Status;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeepAwakeRevocationTest {
    @Test
    void reportsProtectionLostAfterManualSleepWhileTheConversionContinues() throws Exception {
        var system = new RevocableInhibitor();
        var keepAwake = new KeepAwake(system);
        var statuses = new ArrayList<Status>();

        assertEquals("published", keepAwake.during(true, "Slimdeo", () -> {
            var request = system.requests.getFirst();
            assertTrue(request.heldBySystem.get());
            assertEquals(List.of(Status.ACTIVE), statuses);

            request.revoke();
            assertFalse(request.heldBySystem.get());
            assertEquals(List.of(Status.ACTIVE, Status.UNAVAILABLE), statuses);

            request.revoke();
            request.revoke();
            assertEquals(List.of(Status.ACTIVE, Status.UNAVAILABLE), statuses);
            assertEquals(1, system.requests.size());
            return "published";
        }, statuses::add));

        assertEquals(List.of(Status.ACTIVE, Status.UNAVAILABLE, Status.INACTIVE), statuses);
        assertEquals(1, system.requests.getFirst().releases.get());
    }

    @Test
    void invalidationDuringAcquisitionPreventsAnyActiveStatus() throws Exception {
        var system = new RevocableInhibitor();
        system.beforeAcquisitionReturns = RevocableRequest::revoke;
        var keepAwake = new KeepAwake(system);
        var statuses = new ArrayList<Status>();

        assertEquals(42, keepAwake.during(true, "Slimdeo", () -> {
            assertEquals(List.of(Status.UNAVAILABLE), statuses);
            return 42;
        }, statuses::add));

        assertEquals(List.of(Status.UNAVAILABLE, Status.INACTIVE), statuses);
        assertEquals(1, system.requests.getFirst().releases.get());
    }

    @Test
    void lateNotificationsFromTheFinishedOperationDoNotAffectTheNextOne() throws Exception {
        var system = new RevocableInhibitor();
        var keepAwake = new KeepAwake(system);
        var firstStatuses = new ArrayList<Status>();
        var nextStatuses = new ArrayList<Status>();
        keepAwake.during(true, "first batch", () -> {
            system.requests.getFirst().revoke();
            return null;
        }, firstStatuses::add);
        var first = system.requests.getFirst();
        first.revoke();

        keepAwake.during(true, "next batch", () -> {
            var next = system.requests.getLast();
            assertTrue(next.heldBySystem.get());
            first.revoke();
            assertEquals(List.of(Status.ACTIVE, Status.UNAVAILABLE, Status.INACTIVE), firstStatuses);
            assertEquals(List.of(Status.ACTIVE), nextStatuses);
            assertTrue(next.heldBySystem.get());
            return null;
        }, nextStatuses::add);

        system.requests.getLast().revoke();
        assertEquals(List.of(Status.ACTIVE, Status.INACTIVE), nextStatuses);
        assertEquals(List.of(1, 1), system.requests.stream().map(request -> request.releases.get()).toList());
    }

    @Test
    void cancellationCanReleaseWhileAnotherThreadDeliversARevocation() throws Exception {
        var system = new RevocableInhibitor();
        var keepAwake = new KeepAwake(system);
        var statuses = new CopyOnWriteArrayList<Status>();
        var closing = new CountDownLatch(1);
        var notificationReturned = new CountDownLatch(1);
        var workerFailure = new AtomicReference<Throwable>();
        system.beforeReleaseReturns = () -> {
            closing.countDown();
            await(notificationReturned);
        };

        var worker = Thread.ofPlatform().daemon().start(() -> {
            try {
                keepAwake.during(true, "Slimdeo", () -> {
                    throw new InterruptedException("Stop requested");
                }, statuses::add);
            } catch (Throwable failure) {
                workerFailure.set(failure);
            }
        });
        try {
            await(closing);
            system.requests.getFirst().revoke();
        } finally {
            notificationReturned.countDown();
            assertTrue(worker.join(Duration.ofSeconds(6)));
        }

        var stopped = assertInstanceOf(InterruptedException.class, workerFailure.get());
        assertEquals(0, stopped.getSuppressed().length);
        assertEquals(1, system.requests.getFirst().releases.get());
        assertEquals(List.of(Status.ACTIVE, Status.INACTIVE), statuses);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private static final class RevocableInhibitor implements SleepInhibitor {
        private final List<RevocableRequest> requests = new CopyOnWriteArrayList<>();
        private Consumer<RevocableRequest> beforeAcquisitionReturns = request -> { };
        private Runnable beforeReleaseReturns = () -> { };

        @Override
        public Optional<Request> acquire(String reason) {
            return acquire(reason, () -> { });
        }

        @Override
        public Optional<Request> acquire(String reason, Runnable invalidated) {
            var request = new RevocableRequest(invalidated, beforeReleaseReturns);
            requests.add(request);
            beforeAcquisitionReturns.accept(request);
            return Optional.of(request);
        }
    }

    private static final class RevocableRequest implements SleepInhibitor.Request {
        private final AtomicBoolean heldBySystem = new AtomicBoolean(true);
        private final AtomicInteger releases = new AtomicInteger();
        private final Runnable invalidated;
        private final Runnable beforeReleaseReturns;

        private RevocableRequest(Runnable invalidated, Runnable beforeReleaseReturns) {
            this.invalidated = invalidated;
            this.beforeReleaseReturns = beforeReleaseReturns;
        }

        void revoke() {
            heldBySystem.set(false);
            invalidated.run();
        }

        @Override
        public void close() {
            heldBySystem.set(false);
            releases.incrementAndGet();
            beforeReleaseReturns.run();
        }
    }
}
