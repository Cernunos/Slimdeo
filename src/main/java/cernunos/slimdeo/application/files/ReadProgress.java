// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.files;

import java.time.Duration;
import java.util.Objects;
import java.util.OptionalDouble;

/** Logical bytes consumed by one fingerprint pass, not physical disk or network traffic. */
public record ReadProgress(long bytesRead, long expectedBytes, Duration elapsed, Purpose purpose) {
    public enum Purpose { SOURCE, CANDIDATE, OUTPUT }

    public ReadProgress(long bytesRead, long expectedBytes, Duration elapsed) {
        this(bytesRead, expectedBytes, elapsed, Purpose.SOURCE);
    }

    public ReadProgress withPurpose(Purpose measuredPurpose) {
        return new ReadProgress(bytesRead, expectedBytes, elapsed, measuredPurpose);
    }

    public ReadProgress {
        Objects.requireNonNull(elapsed);
        Objects.requireNonNull(purpose);
        if (bytesRead < 0 || expectedBytes < 0 || elapsed.isNegative()) {
            throw new IllegalArgumentException("Negative read measurement");
        }
    }

    /** A file may change during the read; never claim an out-of-range or invented percentage. */
    public OptionalDouble fraction() {
        return expectedBytes > 0 && bytesRead <= expectedBytes
                ? OptionalDouble.of((double) bytesRead / expectedBytes) : OptionalDouble.empty();
    }

    /** Average observed logical read + hash throughput; suppress very short/empty samples. */
    public OptionalDouble bytesPerSecond() {
        return bytesRead > 0 && elapsed.compareTo(Duration.ofMillis(500)) >= 0
                ? OptionalDouble.of(bytesRead / (elapsed.toNanos() / 1_000_000_000.0)) : OptionalDouble.empty();
    }
}
