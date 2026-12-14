// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;

import static cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason.QUICKTIME_VIDEO_TIMELINE_DURATION;
import static cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason.QUICKTIME_VIDEO_TIMELINE_EDIT;
import static cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason.QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS;

/** Video presentation times established from the original QuickTime sample tables. */
record QuickTimeVideoTimeline(long timescale, long origin, List<Frame> frames, boolean fractionalCadence) {
    private static final long PORTRAIT_MP4_CLOCK = 90_000;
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
        if (display == null) {
            return Optional.empty();
        }
        var tables = QuickTimeVideoTables.read(source, display.portraitMp4());
        return tables.isEmpty() ? Optional.empty() : fromTables(tables.orElseThrow(), display.portraitMp4());
    }

    private static Optional<QuickTimeVideoTimeline> fromTables(QuickTimeVideoTables tables, boolean portraitMp4)
            throws IOException, InterruptedException {
        var frames = decodeOrder(tables, portraitMp4);
        frames.sort(Comparator.comparingLong(Frame::pts));
        long start = frames.getFirst().pts();
        var finalFrame = frames.getLast();
        long end = finalFrame.pts() + finalFrame.duration();
        verifyComposition(tables, start, end);
        verifyEdit(tables, start, end, portraitMp4);

        long largestDecodeInterval = 0;
        for (long decodeDuration : tables.durations()) {
            largestDecodeInterval = Math.max(largestDecodeInterval, decodeDuration);
        }
        var presentation = presentationOrder(frames, largestDecodeInterval, tables);
        return presentation.map(intervals -> new QuickTimeVideoTimeline(tables.mediaClock(), 0, intervals,
                tables.fractionalPhase().isPresent()));
    }

    private static List<Frame> decodeOrder(QuickTimeVideoTables tables, boolean portraitMp4)
            throws IOException, InterruptedException {
        var frames = new ArrayList<Frame>(tables.durations().length);
        long dts = 0;
        for (int i = 0; i < tables.durations().length; i++) {
            QuickTimeVideoTables.checkCancelled();
            long delta = tables.durations()[i];
            frames.add(new Frame(dts + tables.offsets()[i], delta, delta));
            dts += delta;
        }
        if (!matchesDuration(dts, tables, portraitMp4)) {
            reconcileTerminalDuration(frames, dts - tables.mediaDuration(), tables, portraitMp4);
        }
        return frames;
    }

    private static void reconcileTerminalDuration(List<Frame> frames, long trim, QuickTimeVideoTables tables,
                                                  boolean portraitMp4) throws UnsupportedSourceException {
        var terminal = frames.getLast();
        if (!portraitMp4 || tables.mediaClock() != PORTRAIT_MP4_CLOCK || trim <= 0
                || trim > PORTRAIT_MP4_TERMINAL_TRIM_TICKS || trim >= terminal.duration()) {
            throw new UnsupportedSourceException(QUICKTIME_VIDEO_TIMELINE_DURATION,
                    "The video decode intervals do not account for the declared media duration.");
        }
        // The unedited MP4 media header can end a few ticks inside its final sample. Keep
        // the earlier intervals from stts and require the decoder to corroborate this end.
        long effectiveDuration = terminal.duration() - trim;
        frames.set(frames.size() - 1, new Frame(terminal.pts(), effectiveDuration, terminal.expectedDecodeDuration()));
    }

    private static boolean matchesDuration(long summed, QuickTimeVideoTables tables, boolean portraitMp4) {
        long declared = tables.mediaDuration();
        // The qualified 90 kHz MP4 clock can declare one extra tick in mdhd. The actual interval
        // still comes from every stts sample and is independently compared with the decoder.
        return summed == declared
                || (portraitMp4 && tables.mediaClock() == PORTRAIT_MP4_CLOCK && summed == declared - 1);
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
                                                            QuickTimeVideoTables tables)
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
        return maximum - minimum > 1 ? Optional.of(intervals) : Optional.empty();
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

    private static void verifyEdit(QuickTimeVideoTables tables, long start, long end, boolean portraitMp4)
            throws UnsupportedSourceException {
        if (tables.edit().isEmpty()) {
            if (start != 0 || !matchesDuration(end, tables, portraitMp4)) {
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
