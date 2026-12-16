// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import cernunos.slimdeo.application.execution.WorkerWait;
import cernunos.slimdeo.application.execution.WorkerWait.Kind;
import cernunos.slimdeo.application.files.ReadProgress;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ObservedFingerprintReadTest {
    @Test
    void observesAnActualBlockedReadWithoutAddingAReadOrChangingTheDigest() throws Exception {
        var clock = new AtomicLong();
        var wait = new WorkerWait(clock::get);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var reads = new ArrayList<ReadProgress>();
        var digest = MessageDigest.getInstance("SHA-256");
        var input = new ByteArrayInputStream(new byte[] {97, 98, 99}) {
            @Override
            public int read(byte[] buffer, int offset, int length) {
                if (calls.incrementAndGet() == 1) {
                    entered.countDown();
                    try {
                        if (!release.await(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("Read barrier not released");
                        }
                    } catch (InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(stopped);
                    }
                }
                return super.read(buffer, offset, length);
            }
        };
        var task = new FutureTask<Void>(() -> wait.work(() -> {
            var meter = new FingerprintMeter(3, clock::get, reads::add);
            WorkspaceSource.consume(input, digest, meter);
            meter.finish();
            return null;
        }));
        var worker = Thread.ofPlatform().daemon().start(task);
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            clock.set(Duration.ofSeconds(12).toNanos());
            assertEquals(Kind.FILE_READ, wait.pending(clock.get()).orElseThrow().kind());
            assertEquals(0, reads.getFirst().bytesRead());
            assertEquals(1, calls.get());
        } finally {
            release.countDown();
            worker.join(5000);
        }
        task.get(5, TimeUnit.SECONDS);
        assertEquals(2, calls.get(), "Exactly the data read and EOF read");
        assertEquals(3L, reads.getLast().bytesRead());
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                HexFormat.of().formatHex(digest.digest()));
        assertTrue(wait.pending(clock.get()).isEmpty());
    }
}
