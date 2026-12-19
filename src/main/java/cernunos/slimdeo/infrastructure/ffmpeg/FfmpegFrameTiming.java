// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.media.LegacyVideoProfile;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.Tracks;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.PICTURE_FIELDS;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.close;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.positiveDuration;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.ratio;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.time;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.timeBase;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.tolerance;

/** Reconciles decoded frame presentation with the qualified source clock. */
final class FfmpegFrameTiming {
    private static final Duration FRAME_REPORT_TIMEOUT = Duration.ofHours(6);
    private static final String PRESENTATION_FRAME_FIELDS = "pts,duration,pkt_duration,interlaced_frame,repeat_pict,"
            + PICTURE_FIELDS + ":frame_side_data=" + QuickTimeDisplay.SIDE_DATA_FIELDS;
    static final String FRAME_FIELDS = "frame=" + PRESENTATION_FRAME_FIELDS;

    private FfmpegFrameTiming() { }

    record Observed(BigDecimal origin, Duration duration, long frames, Optional<QuickTimeVideoTimeline> quickTimeTimeline) { }

    static Path decodeFrameReport(Path input, Path directory, Path report) throws IOException, InterruptedException {
        return decodeFrameReport(input, directory, report, FRAME_FIELDS);
    }

    static Path decodePresentationReport(Path input, Path directory, Path report) throws IOException, InterruptedException {
        return decodeFrameReport(input, directory, report, "frame=pkt_pos," + PRESENTATION_FRAME_FIELDS);
    }

    private static Path decodeFrameReport(Path input, Path directory, Path report, String frameFields)
            throws IOException, InterruptedException {
        try {
            MediaCommands.runToFile(directory, FfmpegTrackLayout.probe(input, "-err_detect", "explode", "-select_streams", "v:0",
                    "-show_entries", frameFields), FRAME_REPORT_TIMEOUT, report);
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.VIDEO_DECODE, failure);
        }
        return report;
    }

    static Observed inspect(Path source, Path frameReport, Tracks tracks, Optional<QuickTimeDisplay> display)
            throws IOException, InterruptedException {
        try {
            var quickTimeTimeline = QuickTimeVideoTimeline.inspect(source, tracks, display);
            if (quickTimeTimeline.isPresent()) {
                return inspectQuickTime(frameReport, tracks, display, quickTimeTimeline.orElseThrow());
            }
            var frameClock = new H264FrameClock(tracks, display);
            var observed = inspectConstant(frameReport, tracks, display, frameClock);
            frameClock.requireBitstreamProof(source, frameReport.toAbsolutePath().getParent(), observed.frames());
            return observed;
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.VIDEO_DECODE, failure);
        } catch (ArithmeticException tooLong) {
            throw new IOException("The input duration cannot be represented", tooLong);
        }
    }

    private static Observed inspectConstant(Path report, Tracks tracks, Optional<QuickTimeDisplay> display,
                                            H264FrameClock frameClock) throws IOException, InterruptedException {
        Row video = tracks.video();
        BigDecimal period = framePeriod(video);
        BigDecimal clock = timeBase(video);
        BigDecimal tolerance = tolerance(clock);
        var legacy = Legacy.read(tracks, clock, period);
        var fallbackDuration = legacy.flatMap(Legacy::fallbackFrameDuration);
        boolean implicitLimitedRange = FfmpegPictureChecks.usesImplicitLimitedRange(tracks);
        try (var frames = new ProbeRows(report, "frame")) {
            Row first = firstFrame(frames, tracks);
            BigDecimal origin = time(first.number("pts"), clock);
            long index = 0;
            BigDecimal end = BigDecimal.ZERO;
            for (Row frame = first; frame != null; frame = frames.next()) {
                var span = frameSpan(frame, origin, clock, fallbackDuration);
                requirePicture(frame, video, implicitLimitedRange, display, frameClock.observeClock(frame));
                if (!progressiveFrame(frame) || !close(span.start(), period.multiply(BigDecimal.valueOf(index)), tolerance)
                        || !close(span.duration(), period, tolerance)) {
                    throw unsupported("The input frame timestamps or durations do not follow a constant cadence.");
                }
                end = span.end();
                index++;
            }
            if (legacy.isPresent() && !legacy.orElseThrow().covers(origin, origin.add(end), tolerance)) {
                throw unsupported("The decoded archive video does not cover its declared timeline.");
            }
            return new Observed(origin, duration(end), index, Optional.empty());
        }
    }

    private static Observed inspectQuickTime(Path report, Tracks tracks, Optional<QuickTimeDisplay> display,
                                             QuickTimeVideoTimeline timeline)
            throws IOException, InterruptedException {
        Row video = tracks.video();
        if (!("1/" + timeline.timescale()).equals(video.field("time_base"))) {
            throw mismatch("The decoded QuickTime frame clock disagrees with the source track timescale.");
        }
        boolean implicitLimitedRange = FfmpegPictureChecks.usesImplicitLimitedRange(tracks);
        boolean rotatedMp4 = display.filter(QuickTimeDisplay::rotatedMp4).isPresent();
        var expected = timeline.frames();
        var terminal = expected.getLast();
        try (var frames = new ProbeRows(report, "frame")) {
            Row observed = firstFrame(frames, tracks);
            for (var planned : expected) {
                requireQuickTimeFrame(observed, planned, timeline.origin(), rotatedMp4 && planned.pts() == terminal.pts());
                requirePicture(observed, video, implicitLimitedRange, display, false);
                observed = frames.next();
            }
            if (observed != null) {
                throw mismatch("The QuickTime decoder reported more frames than the source tables describe.");
            }
        }
        BigDecimal clock = timeBase(video);
        long endTicks = terminal.pts() + terminal.duration();
        if (timeline.declaredStreamDuration().isPresent()
                && (video.number("duration_ts") != timeline.declaredStreamDuration().orElseThrow()
                    || video.number("nb_frames") != expected.size())) {
            throw mismatch("The MP4 decoder reports a different duration or frame count than its sample table.");
        }
        var end = time(endTicks, clock);
        return new Observed(time(timeline.origin(), clock), duration(end), expected.size(), Optional.of(timeline));
    }

    private static void requireQuickTimeFrame(Row frame, QuickTimeVideoTimeline.Frame expected, long origin,
                                              boolean terminalPortraitMp4)
            throws IOException {
        // FFprobe versions can report the last MP4 frame's whole decode interval or its
        // duration clipped at the media header. The qualified stream end is checked separately.
        if (frame == null || frame.number("pts") != origin + expected.pts() || !"0".equals(frame.field("repeat_pict"))) {
            throw mismatch("A decoded QuickTime frame disagrees with the qualified presentation timestamps.");
        }
        if ((frame.field("duration").isEmpty() && frame.field("pkt_duration").isEmpty())
                || !expected.matchesDecodedDuration(frame.duration(), terminalPortraitMp4)) {
            throw new UnsupportedSourceException(Reason.QUICKTIME_VIDEO_TIMELINE_DURATION,
                    "A decoded video frame has no duration or disagrees with the verified source timeline.");
        }
    }

    private static Row firstFrame(ProbeRows frames, Tracks tracks) throws IOException, InterruptedException {
        Row first = frames.next();
        if (first == null) {
            throw new UnsupportedSourceException(Reason.NO_DECODABLE_FRAMES, "The input has no decodable video frames.");
        }
        FfmpegTextSubtitles.checkVideoClock(tracks, first);
        return first;
    }

    private static void requirePicture(Row frame, Row video, boolean implicitLimitedRange, Optional<QuickTimeDisplay> display,
                                       boolean pendingH264ClockProof) throws UnsupportedSourceException {
        if (!"0".equals(frame.field("interlaced_frame"))) {
            throw new UnsupportedSourceException(Reason.INTERLACED_VIDEO, "The input has interlaced frames.");
        }
        FfmpegPictureChecks.requireSourceFrame(frame, video, implicitLimitedRange, display, pendingH264ClockProof);
    }

    static boolean progressiveFrame(Row row) {
        return "0".equals(row.field("interlaced_frame")) && "0".equals(row.field("repeat_pict"));
    }

    static FrameSpan frameSpan(Row frame, BigDecimal origin, BigDecimal clock, Optional<BigDecimal> fallback)
            throws IOException {
        return new FrameSpan(time(frame.number("pts"), clock).subtract(origin), frameDuration(frame, clock, fallback));
    }

    static BigDecimal frameDuration(Row frame, BigDecimal clock, Optional<BigDecimal> fallback) throws IOException {
        if (fallback.isPresent() && frame.field("duration").isEmpty() && frame.field("pkt_duration").isEmpty()) {
            return fallback.orElseThrow();
        }
        return time(positiveDuration(frame), clock);
    }

    static BigDecimal framePeriod(Row stream) throws IOException {
        return BigDecimal.ONE.divide(ratio(stream.field("r_frame_rate"), "source frame rate"), MathContext.DECIMAL128);
    }

    static Duration duration(BigDecimal seconds) {
        long nanos = seconds.movePointRight(9).setScale(0, RoundingMode.HALF_UP).longValueExact();
        return Duration.ofNanos(nanos);
    }

    static FrameSpan expectedSpan(QuickTimeVideoTimeline.Frame frame, BigDecimal clock) {
        return new FrameSpan(time(frame.pts(), clock), time(frame.duration(), clock));
    }

    static Optional<FrameSpan> candidateSpan(Row frame, BigDecimal origin, BigDecimal clock) {
        if (!progressiveFrame(frame)) {
            return Optional.empty();
        }
        try {
            return Optional.of(frameSpan(frame, origin, clock, Optional.empty()));
        } catch (IOException invalidTiming) {
            return Optional.empty();
        }
    }

    static Optional<FrameSpan> terminalSpan(Path candidate, Row decoded, Optional<FrameSpan> actual,
                                            FrameSpan expected, BigDecimal tolerance, PresentationDuration presentation)
            throws InterruptedException {
        if (!presentation.pixelTiming() || presentation.nominal().isEmpty() || actual.isEmpty()) {
            return actual;
        }
        var observed = actual.orElseThrow();
        if (observed.matches(expected, tolerance) || !close(observed.start(), expected.start(), tolerance)) {
            return actual;
        }
        // The last frame has no next PTS. A directly identified SimpleBlock can prove an exact
        // default duration that the 1 ms native frame report can only present rounded down.
        return MatroskaTerminalDuration.read(candidate, decoded)
                .map(duration -> new FrameSpan(observed.start(), duration)).or(() -> actual);
    }

    record FrameSpan(BigDecimal start, BigDecimal duration) {
        BigDecimal end() {
            return start.add(duration);
        }

        boolean matches(FrameSpan expected, BigDecimal tolerance) {
            return close(start, expected.start, tolerance)
                    && close(duration, expected.duration, tolerance) && close(end(), expected.end(), tolerance);
        }
    }

    record PreviousFrame(FrameSpan candidate, FrameSpan source) {
        boolean joins(FrameSpan next, BigDecimal tolerance) {
            return joins(next, tolerance, Optional.empty());
        }

        boolean joins(FrameSpan next, BigDecimal tolerance, Optional<MatroskaDefaultDuration> defaultDuration) {
            // BlockDuration and two independently rounded timestamps can disagree by one tick.
            // Also compare adjacent timestamps with the original presentation interval.
            BigDecimal interval = next.start().subtract(candidate.start());
            return interval.signum() > 0 && close(interval, source.duration(), tolerance)
                    && (close(next.start(), candidate.end(), tolerance)
                        || defaultDuration.filter(value -> value.explains(candidate.duration(), source.duration())).isPresent());
        }
    }

    record MatroskaDefaultDuration(BigDecimal lower, BigDecimal upper, BigDecimal clock) {
        static Optional<MatroskaDefaultDuration> read(Row converted, BigDecimal clock) {
            if (clock.compareTo(BigDecimal.ONE.movePointLeft(3)) != 0) {
                return Optional.empty();
            }
            try {
                return Optional.of(fromAverageFrameRate(converted.field("avg_frame_rate"), clock));
            } catch (IOException unavailableDuration) {
                return Optional.empty();
            }
        }

        static MatroskaDefaultDuration fromAverageFrameRate(String rate, BigDecimal clock) throws IOException {
            BigDecimal period = BigDecimal.ONE.divide(ratio(rate, "Matroska average frame rate"), MathContext.DECIMAL128);
            return new MatroskaDefaultDuration(period.divide(clock, 0, RoundingMode.FLOOR),
                    period.divide(clock, 0, RoundingMode.CEILING), clock);
        }

        boolean explains(BigDecimal observed, BigDecimal source) {
            // FFmpeg omits BlockDuration for either adjacent rounded default tick value.
            // FFprobe then reports the lower tick value even with a corroborated, later next PTS.
            BigDecimal roundedTicks = source.divide(clock, 0, RoundingMode.HALF_UP);
            return observed.compareTo(lower.multiply(clock)) == 0
                    && (roundedTicks.compareTo(lower) == 0 || roundedTicks.compareTo(upper) == 0);
        }
    }

    record PresentationDuration(boolean pixelTiming, Optional<MatroskaDefaultDuration> nominal) {
        static PresentationDuration forSource(Tracks source, Row converted, BigDecimal clock,
                                              Optional<QuickTimeDisplay> display, QuickTimeVideoTimeline timeline) {
            boolean pixelTiming = source.camera().requiresPixelTimingProof();
            boolean qualifiedPixelDefault = pixelTiming && TimedMetadataProfile.hasLimitedSrgbPixelColor(source.video().fields());
            boolean rotatedH264 = timeline.timescale() == QuickTimeVideoTables.PORTRAIT_MP4_CLOCK
                    && display.filter(QuickTimeDisplay::rotatedMp4).isPresent()
                    && "h264".equals(source.video().field("codec_name")) && "avc1".equals(source.video().field("codec_tag_string"));
            return new PresentationDuration(pixelTiming,
                    qualifiedPixelDefault || rotatedH264 ? MatroskaDefaultDuration.read(converted, clock) : Optional.empty());
        }

        boolean matches(FrameSpan candidate, FrameSpan source, BigDecimal tolerance, boolean interior) {
            if (candidate.matches(source, tolerance)) {
                return true;
            }
            // The following, independently verified timestamp proves an interior interval.
            // The final sample always has to prove its own end.
            return interior && close(candidate.start(), source.start(), tolerance)
                    && (pixelTiming || nominal.filter(value -> value.explains(candidate.duration(), source.duration())).isPresent());
        }
    }

    static boolean matchesCandidateSpan(Optional<FrameSpan> actual, FrameSpan expected, Optional<PreviousFrame> previous,
                                       BigDecimal tolerance, boolean interior, PresentationDuration presentation) {
        return actual.filter(span -> presentation.matches(span, expected, tolerance, interior)
                && previous.map(frame -> frame.joins(span, tolerance, presentation.nominal())).orElse(true)).isPresent();
    }

    record Legacy(BigDecimal start, BigDecimal end, Optional<BigDecimal> fallbackFrameDuration) {
        static Optional<Legacy> read(Tracks source, BigDecimal clock, BigDecimal period) throws UnsupportedSourceException {
            if (source.legacyProfile().isEmpty()) {
                return Optional.empty();
            }
            try {
                boolean asf = source.legacyProfile().orElseThrow() == LegacyVideoProfile.ASF_WMV2;
                BigDecimal start = time(source.video().number("start_pts"), clock);
                // FFmpeg exposes ASF's presentation duration against the container clock, even for an offset track.
                BigDecimal origin = asf ? new BigDecimal(source.containerStart()) : start;
                BigDecimal end = origin.add(time(source.video().number("duration_ts"), clock));
                if (end.compareTo(start) > 0) {
                    return Optional.of(new Legacy(start, end, asf ? Optional.of(period) : Optional.empty()));
                }
            } catch (IOException | NumberFormatException missingTimeline) {
                // Archive sources need a declared interval to verify that decoding did not silently stop early.
            }
            throw unsupported("Archive video verification requires a valid declared timeline.");
        }

        boolean covers(BigDecimal observedStart, BigDecimal observedEnd, BigDecimal tolerance) {
            return close(start, observedStart, tolerance) && close(end, observedEnd, tolerance);
        }
    }

    private static UnsupportedSourceException unsupported(String text) {
        return new UnsupportedSourceException(Reason.UNSUPPORTED_FRAME_TIMING, text);
    }

    private static UnsupportedSourceException mismatch(String text) {
        return new UnsupportedSourceException(Reason.QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS, text);
    }
}
