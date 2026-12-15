// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.time.Duration;
import java.util.Objects;
import java.util.OptionalDouble;

/** Logical bytes consumed by one fingerprint pass, not physical disk or network traffic. */
public record ReadProgress(long bytesRead, long expectedBytes, Duration elapsed) {
    public ReadProgress {
        Objects.requireNonNull(elapsed);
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
