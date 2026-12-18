// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.Tracks;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;
import cernunos.slimdeo.infrastructure.ffmpeg.QuickTimeVideoTables.Profile;

import static cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason.QUICKTIME_VIDEO_TIMELINE_DURATION;
import static cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason.QUICKTIME_VIDEO_TIMELINE_EDIT;
import static cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason.QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS;
import static cernunos.slimdeo.infrastructure.ffmpeg.QuickTimeVideoTables.PORTRAIT_MP4_CLOCK;

/** Video presentation times established from the original QuickTime sample tables. */
record QuickTimeVideoTimeline(long timescale, long origin, List<Frame> frames, boolean fractionalCadence,
                              OptionalLong declaredStreamDuration) {
    private static final long PORTRAIT_MP4_TERMINAL_TRIM_TICKS = 2;

    QuickTimeVideoTimeline {
        frames = List.copyOf(frames);
    }

    record Frame(long pts, long duration, long expectedDecodeDuration) {
        boolean matchesDecodedDuration(long value, boolean mayReportPresentationDuration) {
            return value == expectedDecodeDuration || (mayReportPresentationDuration && value == duration);
        }
    }

    static Optional<QuickTimeVideoTimeline> inspect(Path source, QuickTimeDisplay display)
            throws IOException, InterruptedException {
        return display == null ? Optional.empty() : inspect(source, displayProfile(display), Optional.empty());
    }

    static Optional<QuickTimeVideoTimeline> inspect(Path source, Tracks tracks, Optional<QuickTimeDisplay> display)
            throws IOException, InterruptedException {
        var metadata = tracks.camera().timedProfile();
        if (tracks.camera().requiresPixelTimingProof()) {
            var profile = metadata.orElseThrow() == TimedMetadataProfile.PIXEL_MOTION_PHOTO
                    ? Profile.PIXEL_MOTION_PHOTO : Profile.PIXEL_MP4;
            return inspect(source, profile, Optional.of(tracks.video()));
        }
        return inspect(source, display.orElse(null));
    }

    private static Profile displayProfile(QuickTimeDisplay display) {
        return display.rotatedMp4() ? Profile.ROTATED_MP4 : Profile.QUICKTIME;
    }

    private static Optional<QuickTimeVideoTimeline> inspect(Path source, Profile profile, Optional<Row> video)
            throws IOException, InterruptedException {
        var tables = QuickTimeVideoTables.read(source, profile);
        return tables.isEmpty() ? Optional.empty() : fromTables(tables.orElseThrow(), profile, video);
    }

    private static Optional<QuickTimeVideoTimeline> fromTables(QuickTimeVideoTables tables, Profile profile, Optional<Row> video)
            throws IOException, InterruptedException {
        boolean rotatedMp4 = profile == Profile.ROTATED_MP4;
        var frames = decodeOrder(tables, rotatedMp4);
        frames.sort(Comparator.comparingLong(Frame::pts));
        long start = frames.getFirst().pts();
        var finalFrame = frames.getLast();
        long end = finalFrame.pts() + finalFrame.duration();
        verifyComposition(tables, start, end);
        verifyEdit(tables, start, end, rotatedMp4);

        long largestDecodeInterval = 0;
        for (long decodeDuration : tables.durations()) {
            largestDecodeInterval = Math.max(largestDecodeInterval, decodeDuration);
        }
        if (finalFrame.duration() == 0) {
            frames.set(frames.size() - 1, motionPhotoTerminal(tables, finalFrame, largestDecodeInterval, video.orElseThrow()));
        }
        var presentation = presentationOrder(frames, largestDecodeInterval, tables, profile);
        var streamDuration = profile == Profile.QUICKTIME ? OptionalLong.empty() : OptionalLong.of(end);
        return presentation.map(intervals -> new QuickTimeVideoTimeline(tables.mediaClock(), 0, intervals,
                tables.fractionalPhase().isPresent(), streamDuration));
    }

    private static Frame motionPhotoTerminal(QuickTimeVideoTables tables, Frame terminal, long largestInterval, Row video)
            throws IOException {
        // The raw timeline locates the still at the declared end. The playback cadence supplies
        // its interval, which must also match the decoded frame during source verification.
        var rate = FfmpegTimestamps.ratio(video.field("r_frame_rate"), "Motion Photo frame rate");
        long ticks = BigDecimal.valueOf(tables.mediaClock()).divide(rate, 0, RoundingMode.DOWN).longValueExact();
        if (tables.mediaClock() != PORTRAIT_MP4_CLOCK || ticks <= 0 || ticks > largestInterval) {
            throw new UnsupportedSourceException(QUICKTIME_VIDEO_TIMELINE_DURATION,
                    "The final Motion Photo still has no qualified playback duration.");
        }
        return new Frame(terminal.pts(), ticks, ticks);
    }

    private static List<Frame> decodeOrder(QuickTimeVideoTables tables, boolean rotatedMp4)
            throws IOException, InterruptedException {
        var frames = new ArrayList<Frame>(tables.durations().length);
        long dts = 0;
        for (int i = 0; i < tables.durations().length; i++) {
            QuickTimeVideoTables.checkCancelled();
            long delta = tables.durations()[i];
            frames.add(new Frame(dts + tables.offsets()[i], delta, delta));
            dts += delta;
        }
        if (!matchesDuration(dts, tables, rotatedMp4)) {
            reconcileTerminalDuration(frames, dts - tables.mediaDuration(), tables, rotatedMp4);
        }
        return frames;
    }

    private static void reconcileTerminalDuration(List<Frame> frames, long trim, QuickTimeVideoTables tables,
                                                  boolean rotatedMp4) throws UnsupportedSourceException {
        var terminal = frames.getLast();
        if (!rotatedMp4 || tables.mediaClock() != PORTRAIT_MP4_CLOCK || trim <= 0
                || trim > PORTRAIT_MP4_TERMINAL_TRIM_TICKS || trim >= terminal.duration()) {
            throw new UnsupportedSourceException(QUICKTIME_VIDEO_TIMELINE_DURATION,
                    "The video decode intervals do not account for the declared media duration.");
        }
        // The unedited MP4 media header can end a few ticks inside its final sample. Keep
        // the earlier intervals from stts and require the decoder to corroborate this end.
        long effectiveDuration = terminal.duration() - trim;
        frames.set(frames.size() - 1, new Frame(terminal.pts(), effectiveDuration, terminal.expectedDecodeDuration()));
    }

    private static boolean matchesDuration(long summed, QuickTimeVideoTables tables, boolean rotatedMp4) {
        long declared = tables.mediaDuration();
        // The qualified 90 kHz MP4 clock can declare one extra tick in mdhd. The actual interval
        // still comes from every stts sample and is independently compared with the decoder.
        return summed == declared
                || (rotatedMp4 && tables.mediaClock() == PORTRAIT_MP4_CLOCK && summed == declared - 1);
    }

    private static void verifyComposition(QuickTimeVideoTables tables, long start, long end) throws IOException {
        if (tables.composition().isEmpty()) {
            return;
        }
        long min = tables.offsets()[0];
        long max = min;
        for (long offset : tables.offsets()) {
            min = Math.min(min, offset);
            max = Math.max(max, offset);
        }
        var declared = tables.composition().orElseThrow();
        if (!declared.equals(new QuickTimeVideoTables.Composition(Math.max(0, -min), min, max, start, end))) {
            throw new UnsupportedSourceException(QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS,
                    "The declared QuickTime composition bounds disagree with the video sample times.");
        }
    }

    private static Optional<List<Frame>> presentationOrder(List<Frame> frames, long maxDecodeInterval,
                                                            QuickTimeVideoTables tables, Profile profile)
            throws IOException, InterruptedException {
        var intervals = new ArrayList<Frame>(frames.size());
        long start = frames.getFirst().pts();
        long minimum = Long.MAX_VALUE;
        long maximum = 0;
        for (int i = 0; i < frames.size(); i++) {
            QuickTimeVideoTables.checkCancelled();
            var frame = frames.get(i);
            // Only the last displayed frame keeps its decode duration. Earlier frames end at the next PTS.
            long duration = i + 1 == frames.size() ? frame.duration() : frames.get(i + 1).pts() - frame.pts();
            verifyInterval(duration, maxDecodeInterval);
            intervals.add(new Frame(frame.pts() - start, duration, frame.expectedDecodeDuration()));
            minimum = Math.min(minimum, duration);
            maximum = Math.max(maximum, duration);
        }
        if (tables.fractionalPhase().isPresent()) {
            QuickTimeFractionalCadence.requirePresentation(tables.fractionalPhase().orElseThrow(), intervals);
            return Optional.of(intervals);
        }
        // One-tick intervals can accumulate drift against the nominal frame rate on a portrait MP4's 90 kHz clock.
        // Retain its independently verified sample times for full encode and comparison.
        long constantCadenceVariation = profile == Profile.ROTATED_MP4 && tables.mediaClock() == PORTRAIT_MP4_CLOCK ? 0 : 1;
        return profile.pixel() || maximum - minimum > constantCadenceVariation ? Optional.of(intervals) : Optional.empty();
    }

    private static void verifyInterval(long interval, long maxDecodeInterval) throws IOException {
        if (interval <= 0) {
            throw new UnsupportedSourceException(QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS,
                    "The video has duplicate presentation timestamps.");
        }
        if (interval > maxDecodeInterval) {
            throw new UnsupportedSourceException(QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS,
                    "A gap between video timestamps exceeds every declared decode interval.");
        }
    }

    private static void verifyEdit(QuickTimeVideoTables tables, long start, long end, boolean rotatedMp4)
            throws UnsupportedSourceException {
        if (tables.edit().isEmpty()) {
            if (start != 0 || !matchesDuration(end, tables, rotatedMp4)) {
                throw new UnsupportedSourceException(QUICKTIME_VIDEO_TIMELINE_EDIT,
                        "The unedited video does not cover its declared media duration from time zero.");
            }
            return;
        }
        var edit = tables.edit().orElseThrow();
        if (start < 0 || start != edit.mediaStart()) {
            throw new UnsupportedSourceException(QUICKTIME_VIDEO_TIMELINE_EDIT,
                    "The video edit does not start on the first presented image.");
        }
        var mediaLength = BigInteger.valueOf(end - start).multiply(BigInteger.valueOf(tables.movieClock()));
        var movieLength = BigInteger.valueOf(edit.movieDuration()).multiply(BigInteger.valueOf(tables.mediaClock()));
        if (!mediaLength.equals(movieLength)) {
            throw new UnsupportedSourceException(QUICKTIME_VIDEO_TIMELINE_EDIT,
                    "The video edit does not cover the complete presentation through its final sample duration.");
        }
    }
}
