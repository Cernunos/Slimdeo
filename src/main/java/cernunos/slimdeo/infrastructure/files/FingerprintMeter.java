// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import cernunos.slimdeo.application.conversion.ReadProgress;

/** Reports the existing digest loop, at most twice a second plus its boundaries. */
final class FingerprintMeter {
    private static final long INTERVAL_NANOS = Duration.ofMillis(500).toNanos();
    private final long total;
    private final LongSupplier clock;
    private final Consumer<ReadProgress> listener;
    private final long start;
    private long lastReported;
    private long bytes;

    FingerprintMeter(long total, LongSupplier clock, Consumer<ReadProgress> listener) {
        this.total = total;
        this.clock = clock;
        this.listener = listener;
        start = clock.getAsLong();
        report(start);
    }

    void read(int count) {
        bytes = Math.addExact(bytes, count);
        long now = clock.getAsLong();
        if (now - lastReported >= INTERVAL_NANOS) {
            report(now);
        }
    }

    void finish() {
        report(clock.getAsLong());
    }

    private void report(long now) {
        lastReported = now;
        listener.accept(new ReadProgress(bytes, total, Duration.ofNanos(now - start)));
    }
}
