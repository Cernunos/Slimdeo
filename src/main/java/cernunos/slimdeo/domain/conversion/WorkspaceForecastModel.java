// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.domain.conversion;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import cernunos.slimdeo.domain.conversion.WorkspaceForecast.Profile;
import cernunos.slimdeo.domain.conversion.WorkspaceForecast.Sample;

/** Qualification policy for projecting the destination work peak from explicit analysis. */
public final class WorkspaceForecastModel {
    private static final long NANOS_PER_SECOND = 1_000_000_000L;
    private static final long EXCERPT_WINDOW_NANOS = 3 * NANOS_PER_SECOND;
    private static final long EXCERPT_REPORT_BYTES_PER_FRAME = 500;
    private static final long FULL_REPORT_BYTES_PER_FRAME = 1000;
    private static final long AAC_REPORT_BYTES_PER_SECOND = 20 * 1024;
    private static final long EXCERPT_OVERHEAD = 4 * 1024;
    private static final long ALLOCATION_MARGIN = 32 * 1024;
    private static final Duration MIN_SHORT_DURATION = Duration.ofMillis(1200);
    private static final Duration MAX_SHORT_DURATION = Duration.ofSeconds(14);
    private static final Duration MIN_LONG_DURATION = Duration.ofSeconds(30);
    private static final Duration MAX_LONG_DURATION = Duration.ofMinutes(3);
    private static final Set<Profile> QUALIFIED_LONG_PROFILES =
            Set.of(Profile.H264_MP4_SILENT, Profile.H264_MATROSKA_AAC_32_KHZ);

    private WorkspaceForecastModel() { }

    public static Optional<WorkspaceForecast> estimate(Sample sample, int targetVmaf, long preparedBytes,
                                                        long sampledMkvBytes, long sourceBytes, long mkvCentralBytes,
                                                        long mkvUpperBytes) {
        if (targetVmaf != 95 || !withinEnvelope(sample) || preparedBytes <= 0 || sampledMkvBytes <= 0
                || sourceBytes <= 0 || mkvCentralBytes <= 0 || mkvUpperBytes < mkvCentralBytes) {
            return Optional.empty();
        }
        try {
            long sampled = Math.addExact(Math.addExact(preparedBytes, sampledMkvBytes), excerptReport(sample));
            // The retained eligible candidate can occupy almost as many bytes as the source.
            long full = Math.addExact(Math.addExact(mkvUpperBytes, fullReports(sample)), sourceBytes - 1);
            long peak = Math.addExact(Math.max(sampled, full), ALLOCATION_MARGIN);
            return Optional.of(new WorkspaceForecast(peak, Math.min(sourceBytes - 1, mkvUpperBytes)));
        } catch (ArithmeticException unrepresentable) {
            return Optional.empty();
        }
    }

    private static boolean withinEnvelope(Sample sample) {
        return (withinShortEnvelope(sample) || withinLongEnvelope(sample)) && withinCadence(sample);
    }

    private static boolean withinShortEnvelope(Sample sample) {
        return sample.width() >= 128 && sample.width() <= 1280 && sample.height() >= 96 && sample.height() <= 720
                && sample.frameCount() <= 140 && sample.duration().compareTo(MIN_SHORT_DURATION) >= 0
                && sample.duration().compareTo(MAX_SHORT_DURATION) <= 0;
    }

    private static boolean withinLongEnvelope(Sample sample) {
        boolean qualifiedResolution = (sample.width() == 1280 && sample.height() == 720)
                || (sample.width() == 1920 && sample.height() == 1080);
        return QUALIFIED_LONG_PROFILES.contains(sample.profile()) && qualifiedResolution && sample.frameCount() <= 1800
                && sample.duration().compareTo(MIN_LONG_DURATION) >= 0
                && sample.duration().compareTo(MAX_LONG_DURATION) <= 0;
    }

    private static boolean withinCadence(Sample sample) {
        long nanos = sample.duration().toNanos();
        long frames = sample.frameCount() * NANOS_PER_SECOND;
        return 10 * nanos <= frames && frames <= 25 * nanos;
    }

    private static long excerptReport(Sample sample) {
        long excerptFrames = Math.min(sample.frameCount(),
                Math.ceilDiv(sample.frameCount() * EXCERPT_WINDOW_NANOS, sample.duration().toNanos()));
        return EXCERPT_REPORT_BYTES_PER_FRAME * excerptFrames + EXCERPT_OVERHEAD;
    }

    private static long fullReports(Sample sample) {
        long audio = sample.profile() == Profile.H264_MATROSKA_AAC_32_KHZ
                ? Math.ceilDiv(AAC_REPORT_BYTES_PER_SECOND * sample.duration().toNanos(), NANOS_PER_SECOND) : 0;
        return FULL_REPORT_BYTES_PER_FRAME * sample.frameCount() + audio;
    }
}
