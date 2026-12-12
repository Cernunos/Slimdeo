// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import io.github.cernunos.slimdeo.application.KeepAwake.Status;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeepAwakeTest {
    @Test
    void disabledOperationDoesNotRequestAnyProtection() throws Exception {
        var keepAwake = new KeepAwake(reason -> {
            throw new AssertionError("This operation did not opt in");
        });
        var statuses = new ArrayList<Status>();

        assertEquals(42, keepAwake.during(false, "Slimdeo", () -> 42, statuses::add));
        assertTrue(statuses.isEmpty());
    }

    @Test
    void unavailableProtectionIsReportedAndTheOperationStillRuns() throws Exception {
        for (SleepInhibitor inhibitor : List.<SleepInhibitor>of(reason -> Optional.empty(), reason -> {
            throw new SecurityException("Policy denied the request");
        })) {
            var statuses = new ArrayList<Status>();
            var keepAwake = new KeepAwake(inhibitor);

            assertEquals("published", keepAwake.during(true, "Slimdeo", () -> {
                assertEquals(List.of(Status.UNAVAILABLE), statuses);
                return "published";
            }, statuses::add));
            assertEquals(List.of(Status.UNAVAILABLE, Status.INACTIVE), statuses);
        }
    }

    @Test
    void separateOperationsReleaseTheirOwnRequestBeforeAnotherBegins() throws Exception {
        var events = new ArrayList<String>();
        var keepAwake = new KeepAwake(reason -> {
            events.add("request " + reason);
            return Optional.of(() -> events.add("release " + reason));
        });
        for (String reason : List.of("first", "next")) {
            keepAwake.during(true, reason, () -> {
                events.add("work " + reason);
                return null;
            }, status -> events.add(status.name()));
        }

        assertEquals(List.of("request first", "ACTIVE", "work first", "release first", "INACTIVE",
                "request next", "ACTIVE", "work next", "release next", "INACTIVE"), events);
    }

    @Test
    void releaseFollowsWorkerFailureAndPreservesTheCause() {
        var releases = new AtomicInteger();
        var keepAwake = new KeepAwake(reason -> Optional.of(releases::incrementAndGet));
        var failure = new IOException("The conversion failed");
        var statuses = new ArrayList<Status>();

        assertSame(failure, assertThrows(IOException.class,
                () -> keepAwake.during(true, "Slimdeo", () -> { throw failure; }, statuses::add)));
        assertEquals(1, releases.get());
        assertEquals(List.of(Status.ACTIVE, Status.INACTIVE), statuses);
    }

    @Test
    void interruptingTheWorkerKeepsTheRequestUntilWorkCleanupFinishes() throws Exception {
        var started = new CountDownLatch(1);
        var blocked = new CountDownLatch(1);
        var activeRequests = new AtomicInteger();
        var exception = new AtomicReference<Throwable>();
        var keepAwake = new KeepAwake(reason -> {
            activeRequests.incrementAndGet();
            return Optional.of(activeRequests::decrementAndGet);
        });
        var worker = Thread.ofPlatform().daemon().start(() -> {
            try {
                keepAwake.during(true, "Slimdeo", () -> {
                    try {
                        started.countDown();
                        blocked.await();
                    } finally {
                        assertEquals(1, activeRequests.get());
                    }
                    return null;
                }, status -> { });
            } catch (Throwable failure) {
                exception.set(failure);
            }
        });
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertEquals(1, activeRequests.get());
        } finally {
            worker.interrupt();
            assertTrue(worker.join(Duration.ofSeconds(5)));
        }
        assertFalse(worker.isAlive());
        assertInstanceOf(InterruptedException.class, exception.get());
        assertEquals(0, activeRequests.get());
    }

    @Test
    void cancellationBetweenAcceptanceAndWorkReleasesWithoutStartingTheWork() {
        var releases = new AtomicInteger();
        var keepAwake = new KeepAwake(reason -> {
            Thread.currentThread().interrupt();
            return Optional.of(releases::incrementAndGet);
        });
        var statuses = new ArrayList<Status>();
        try {
            assertThrows(InterruptedException.class, () -> keepAwake.during(true, "Slimdeo", () -> {
                throw new AssertionError("The operation was cancelled");
            }, statuses::add));
        } finally {
            Thread.interrupted();
        }
        assertEquals(1, releases.get());
        assertEquals(List.of(Status.INACTIVE), statuses);
    }
}
