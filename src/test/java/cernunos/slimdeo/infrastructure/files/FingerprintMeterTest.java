// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;
import cernunos.slimdeo.application.conversion.ReadProgress;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FingerprintMeterTest {
    @Test
    void emitsOnlyMeasuredBytesAtBoundedIntervalsAndAtTheBoundaries() {
        var clock = new AtomicLong();
        var readings = new ArrayList<ReadProgress>();
        var meter = new FingerprintMeter(1000, clock::get, readings::add);
        assertEquals(new ReadProgress(0, 1000, Duration.ZERO), readings.getFirst());
        for (int i = 0; i < 499; i++) {
            clock.addAndGet(1_000_000);
            meter.read(1);
        }
        assertEquals(1, readings.size());
        clock.addAndGet(1_000_000);
        meter.read(1);
        assertEquals(500, readings.getLast().bytesRead());
        assertEquals(0.5, readings.getLast().fraction().orElseThrow());
        assertEquals(1000.0, readings.getLast().bytesPerSecond().orElseThrow());
        clock.addAndGet(250_000_000);
        meter.read(500);
        meter.finish();
        assertEquals(3, readings.size());
        assertEquals(1000, readings.getLast().bytesRead());
        assertEquals(1.0, readings.getLast().fraction().orElseThrow());
    }

    @Test
    void neverInventsAFractionOrSpeedForInsufficientEvidence() {
        assertTrue(new ReadProgress(0, 0, Duration.ZERO).fraction().isEmpty());
        assertTrue(new ReadProgress(0, 1000, Duration.ofSeconds(2)).bytesPerSecond().isEmpty());
        assertTrue(new ReadProgress(900, 1000, Duration.ofMillis(499)).bytesPerSecond().isEmpty());
        assertTrue(new ReadProgress(1001, 1000, Duration.ofSeconds(1)).fraction().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new ReadProgress(-1, 2, Duration.ZERO));
    }
}
