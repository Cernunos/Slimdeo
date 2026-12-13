// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Converts ffprobe ticks to seconds and defines the verification tolerance. */
final class FfmpegTimestamps {
    private static final BigDecimal MAX_TICK = new BigDecimal("0.001");

    private FfmpegTimestamps() {
    }

    static long positiveDuration(Row row) throws IOException {
        long duration = row.duration();
        if (duration <= 0) {
            throw new IOException("ffprobe did not report a positive media duration");
        }
        return duration;
    }

    static BigDecimal ratio(String value, String name) throws IOException {
        String[] parts = value.split("/", -1);
        try {
            if (parts.length != 2) {
                throw new NumberFormatException("Missing rational denominator");
            }
            BigDecimal numerator = BigDecimal.valueOf(Long.parseLong(parts[0]));
            BigDecimal denominator = BigDecimal.valueOf(Long.parseLong(parts[1]));
            if (numerator.signum() <= 0 || denominator.signum() <= 0) {
                throw new NumberFormatException("Time scale components must be positive");
            }
            return numerator.divide(denominator, MathContext.DECIMAL128);
        } catch (NumberFormatException failure) {
            throw new IOException("ffprobe did not report a valid " + name, failure);
        }
    }

    static BigDecimal timeBase(Row stream) throws IOException {
        return ratio(stream.field("time_base"), "stream time base");
    }

    static BigDecimal time(long ticks, BigDecimal timeBase) {
        return timeBase.multiply(BigDecimal.valueOf(ticks));
    }

    static BigDecimal tolerance(BigDecimal original, BigDecimal converted) {
        // Matroska and the input muxer may use different clocks. Allow at most a millisecond of quantization.
        return tolerance(original.max(converted));
    }

    static BigDecimal tolerance(BigDecimal timeBase) {
        return timeBase.min(MAX_TICK);
    }

    static boolean close(BigDecimal first, BigDecimal second, BigDecimal tolerance) {
        return first.subtract(second).abs().compareTo(tolerance) <= 0;
    }
}
