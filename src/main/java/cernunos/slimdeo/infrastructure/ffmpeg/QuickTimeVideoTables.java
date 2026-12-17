// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.Box;

import static cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason.QUICKTIME_VIDEO_TIMELINE_DURATION;
import static cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason.QUICKTIME_VIDEO_TIMELINE_EDIT;
import static cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason.QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS;
import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.type;

/** Observes the bounded video timing tables of a non-fragmented QuickTime movie. */
record QuickTimeVideoTables(long mediaClock, long mediaDuration, long movieClock, Optional<Edit> edit,
                            long[] durations, long[] offsets, Optional<Composition> composition,
                            Optional<QuickTimeFractionalCadence.Phase> fractionalPhase) {
    static final long PORTRAIT_MP4_CLOCK = 90_000;
    private static final int MAX_BOXES = 4096;
    private static final int MAX_SAMPLES = 100_000;
    private static final long MAX_MOVIE_BYTES = 16L * 1024 * 1024;
    private static final int FULLBOX_V1 = 1 << 24;
    private static final int NORMAL_RATE = 1 << 16;

    record Edit(long movieDuration, long mediaStart) { }

    record Composition(long shift, long minimumOffset, long maximumOffset, long start, long end) { }

    enum Profile {
        QUICKTIME, ROTATED_MP4, PIXEL_MP4, PIXEL_MOTION_PHOTO;

        boolean pixel() {
            return this == PIXEL_MP4 || this == PIXEL_MOTION_PHOTO;
        }
    }

    private enum Timing {
        CONSTANT, ONE_TICK_VARIATION, VARIABLE, FRACTIONAL;

        boolean requiresSampleProof(Profile profile) {
            return switch (this) {
                case CONSTANT -> profile.pixel();
                case ONE_TICK_VARIATION -> profile.pixel() || profile == Profile.ROTATED_MP4;
                case VARIABLE, FRACTIONAL -> true;
            };
        }

        boolean supportsClock(Profile profile, long timescale) {
            return switch (this) {
                case FRACTIONAL -> timescale == QuickTimeFractionalCadence.CLOCK;
                case ONE_TICK_VARIATION -> profile != Profile.ROTATED_MP4 || timescale == PORTRAIT_MP4_CLOCK;
                default -> true;
            };
        }
    }

    private record MediaClock(long timescale, long duration) { }

    static Optional<QuickTimeVideoTables> read(Path source, Profile profile) throws IOException, InterruptedException {
        try (var file = new RandomAccessFile(source.toFile(), "r")) {
            var top = boxes(file, 0, file.length());
            var movieBox = required(top, "moov");
            if (movieBox.length() > MAX_MOVIE_BYTES) {
                throw invalid("The QuickTime video timing proof exceeded its movie-box budget.");
            }
            var movie = children(file, movieBox);
            if (optional(top, "moof").isPresent() || optional(movie, "mvex").isPresent()) {
                throw invalid("A fragmented QuickTime movie does not qualify for variable video timing.");
            }
            return read(file, movie, profile);
        } catch (IsoMediaBoxes.InvalidBox | EOFException failure) {
            var refusal = invalid("The QuickTime video timing table is truncated or invalid.");
            refusal.initCause(failure);
            throw refusal;
        }
    }

    static Optional<QuickTimeVideoTables> read(RandomAccessFile file, List<Box> movie, Profile profile)
            throws IOException, InterruptedException {
        return readTrack(file, movie, videoTrack(file, movie), profile);
    }

    private static Optional<QuickTimeVideoTables> readTrack(RandomAccessFile file, List<Box> movie, List<Box> track,
                                                          Profile profile)
            throws IOException, InterruptedException {
        var media = children(file, required(track, "mdia"));
        var information = children(file, required(media, "minf"));
        var samples = children(file, required(information, "stbl"));
        if (profile == Profile.ROTATED_MP4) {
            requireUneditedPresentation(track, samples);
        }
        var decoding = required(samples, "stts");
        var timing = timing(file, decoding);
        if (!timing.requiresSampleProof(profile)) {
            return Optional.empty();
        }
        if (profile.pixel()) {
            requireUneditedPresentation(track, samples);
        }
        var clock = clock(file, required(media, "mdhd"));
        if (!timing.supportsClock(profile, clock.timescale())) {
            return Optional.empty();
        }
        int count = sampleCount(file, required(samples, "stsz"));
        var durations = decodeIntervals(file, decoding, count, profile == Profile.PIXEL_MOTION_PHOTO);
        var fractionalPhase = timing == Timing.FRACTIONAL ? QuickTimeFractionalCadence.decodePhase(durations)
                : Optional.<QuickTimeFractionalCadence.Phase>empty();
        if (timing == Timing.FRACTIONAL && fractionalPhase.isEmpty()) {
            // These STTS can still belong to an existing constant-cadence profile.
            return Optional.empty();
        }
        long movieClock = clock(file, required(movie, "mvhd")).timescale();
        var composition = composition(file, optional(samples, "cslg"));
        var offsets = offsets(file, optional(samples, "ctts"), count, composition.isPresent());
        var edit = edit(file, optional(track, "edts"));
        return Optional.of(new QuickTimeVideoTables(clock.timescale(), clock.duration(), movieClock, edit, durations,
                offsets, composition, fractionalPhase));
    }

    private static void requireUneditedPresentation(List<Box> track, List<Box> samples) throws UnsupportedSourceException {
        if (optional(track, "edts").isPresent()) {
            throw refusal(QUICKTIME_VIDEO_TIMELINE_EDIT, "The qualified MP4 must play the complete video without an edit list.");
        }
        if (optional(samples, "ctts").isPresent() || optional(samples, "cslg").isPresent()) {
            throw invalid("The qualified MP4 must present video samples in decode order.");
        }
    }

    private static Timing timing(RandomAccessFile file, Box box) throws IOException, InterruptedException {
        requireVersionZero(file, box);
        long entries = readUint(file, box, 4);
        if (entries == 0 || box.payloadLength() != 8 + entries * 8) {
            throw refusal(QUICKTIME_VIDEO_TIMELINE_DURATION, "The video timing table has an invalid entry count or length.");
        }
        long minimum = Long.MAX_VALUE;
        long maximum = 0;
        long longIntervals = 0;
        for (long i = 0; i < entries; i++) {
            checkCancelled();
            long samples = Integer.toUnsignedLong(file.readInt());
            long interval = Integer.toUnsignedLong(file.readInt());
            minimum = Math.min(minimum, interval);
            maximum = Math.max(maximum, interval);
            if (maximum - minimum > 1) {
                return Timing.VARIABLE;
            }
            if (interval == QuickTimeFractionalCadence.LONG_INTERVAL) {
                longIntervals += samples;
            }
        }
        if (minimum == QuickTimeFractionalCadence.SHORT_INTERVAL && longIntervals >= 2) {
            return Timing.FRACTIONAL;
        }
        return minimum == maximum ? Timing.CONSTANT : Timing.ONE_TICK_VARIATION;
    }

    private static List<Box> videoTrack(RandomAccessFile file, List<Box> movie)
            throws IOException, InterruptedException {
        List<Box> video = List.of();
        for (Box child : movie) {
            if (child.type() != type("trak")) {
                continue;
            }
            var track = children(file, child);
            var media = children(file, required(track, "mdia"));
            if (readInt(file, required(media, "hdlr"), 8) == type("vide")) {
                if (!video.isEmpty()) {
                    throw invalid("The QuickTime video timing proof requires just one video track.");
                }
                video = track;
            }
        }
        if (video.isEmpty()) {
            throw invalid("The QuickTime video timing table has no corresponding video track.");
        }
        return video;
    }

    private static MediaClock clock(RandomAccessFile file, Box header) throws IOException {
        int version = version(file, header);
        int timescaleOffset = version == 0 ? 12 : 20;
        long timescale = readUint(file, header, timescaleOffset);
        long duration = version == 0 ? readUint(file, header, timescaleOffset + 4)
                : readLong(file, header, timescaleOffset + 4);
        if (timescale == 0 || duration <= 0) {
            throw refusal(QUICKTIME_VIDEO_TIMELINE_DURATION, "The video timing header lacks a positive clock or duration.");
        }
        return new MediaClock(timescale, duration);
    }

    private static int sampleCount(RandomAccessFile file, Box box) throws IOException {
        requireVersionZero(file, box);
        long sampleSize = readUint(file, box, 4);
        long count = readUint(file, box, 8);
        if (count == 0 || count > MAX_SAMPLES || box.payloadLength() != (sampleSize == 0 ? 12 + count * 4 : 12)) {
            throw invalid("The video sample-size table has an unsupported count or length.");
        }
        return (int) count;
    }

    private static long[] decodeIntervals(RandomAccessFile file, Box box, int count, boolean terminalStill)
            throws IOException, InterruptedException {
        requireVersionZero(file, box);
        var result = expand(file, box, count, QUICKTIME_VIDEO_TIMELINE_DURATION, false);
        for (int index = 0; index < result.length; index++) {
            if (result[index] == 0 && !(terminalStill && index == result.length - 1 && index > 0)) {
                throw refusal(QUICKTIME_VIDEO_TIMELINE_DURATION, "A video sample has no positive decode duration.");
            }
        }
        return result;
    }

    private static long[] offsets(RandomAccessFile file, Optional<Box> box, int count, boolean hasComposition)
            throws IOException, InterruptedException {
        if (box.isEmpty()) {
            return new long[count];
        }
        var table = box.orElseThrow();
        int version = version(file, table);
        // Core Media uses signed v0 offsets with cslg. Without that corroboration v0 uses unsigned offsets.
        return expand(file, table, count, QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS, version == 1 || hasComposition);
    }

    private static long[] expand(RandomAccessFile file, Box box, int count, Reason reason, boolean signed)
            throws IOException, InterruptedException {
        long entries = readUint(file, box, 4);
        if (entries == 0 || entries > count || box.payloadLength() != 8 + entries * 8) {
            throw refusal(reason, "The video timing table has an invalid entry count or length.");
        }
        var result = new long[count];
        int start = 0;
        for (long i = 0; i < entries; i++) {
            checkCancelled();
            long samples = Integer.toUnsignedLong(file.readInt());
            int value = file.readInt();
            if (samples == 0 || samples > count - start) {
                throw refusal(reason, "The video timing table exceeds the declared sample count.");
            }
            int end = start + (int) samples;
            Arrays.fill(result, start, end, signed ? value : Integer.toUnsignedLong(value));
            start = end;
        }
        if (start != count) {
            throw refusal(reason, "The video timing table leaves samples without declared times.");
        }
        return result;
    }

    private static Optional<Composition> composition(RandomAccessFile file, Optional<Box> box) throws IOException {
        if (box.isEmpty()) {
            return Optional.empty();
        }
        var table = box.orElseThrow();
        int width = version(file, table) == 0 ? Integer.BYTES : Long.BYTES;
        if (table.payloadLength() != 4 + 5L * width) {
            throw invalid("The QuickTime composition bounds have an invalid length.");
        }
        var values = new long[5];
        for (int i = 0; i < values.length; i++) {
            values[i] = width == Integer.BYTES ? file.readInt() : file.readLong();
        }
        return Optional.of(new Composition(values[0], values[1], values[2], values[3], values[4]));
    }

    private static Optional<Edit> edit(RandomAccessFile file, Optional<Box> edits) throws IOException, InterruptedException {
        if (edits.isEmpty()) {
            return Optional.empty();
        }
        var table = required(children(file, edits.orElseThrow()), "elst");
        int width = version(file, table) == 0 ? Integer.BYTES : Long.BYTES;
        if (readUint(file, table, 4) != 1 || table.payloadLength() != 12 + 2L * width) {
            throw refusal(QUICKTIME_VIDEO_TIMELINE_EDIT, "The video requires a single uninterrupted media edit.");
        }
        long duration = width == Integer.BYTES ? Integer.toUnsignedLong(file.readInt()) : file.readLong();
        long mediaStart = width == Integer.BYTES ? file.readInt() : file.readLong();
        if (duration <= 0 || mediaStart < 0 || file.readInt() != NORMAL_RATE) {
            throw refusal(QUICKTIME_VIDEO_TIMELINE_EDIT, "The video edit is empty or plays at an unsupported rate.");
        }
        return Optional.of(new Edit(duration, mediaStart));
    }

    private static int version(RandomAccessFile file, Box box) throws IOException {
        return switch (readInt(file, box, 0)) {
            case 0 -> 0;
            case FULLBOX_V1 -> 1;
            default -> throw invalid("A QuickTime video timing box has unsupported flags or version.");
        };
    }

    private static void requireVersionZero(RandomAccessFile file, Box box) throws IOException {
        if (version(file, box) != 0) {
            throw invalid("A QuickTime video sample table requires version zero.");
        }
    }

    private static long readUint(RandomAccessFile file, Box box, int offset) throws IOException {
        return Integer.toUnsignedLong(readInt(file, box, offset));
    }

    private static int readInt(RandomAccessFile file, Box box, int offset) throws IOException {
        seek(file, box, offset, Integer.BYTES);
        return file.readInt();
    }

    private static long readLong(RandomAccessFile file, Box box, int offset) throws IOException {
        seek(file, box, offset, Long.BYTES);
        return file.readLong();
    }

    private static void seek(RandomAccessFile file, Box box, int offset, int width) throws IOException {
        if (box.payloadLength() < offset + width) {
            throw new EOFException("The QuickTime video timing field is truncated.");
        }
        file.seek(box.payload() + offset);
    }

    private static List<Box> children(RandomAccessFile file, Box box) throws IOException, InterruptedException {
        return boxes(file, box.payload(), box.end());
    }

    private static List<Box> boxes(RandomAccessFile file, long start, long end) throws IOException, InterruptedException {
        var result = new ArrayList<Box>();
        for (long offset = start; offset < end; ) {
            checkCancelled();
            if (result.size() == MAX_BOXES) {
                throw invalid("The QuickTime video timing proof exceeded its box budget.");
            }
            var box = IsoMediaBoxes.header(file, offset, end);
            result.add(box);
            offset = box.end();
        }
        return result;
    }

    private static Box required(List<Box> boxes, String tag) throws UnsupportedSourceException {
        return optional(boxes, tag).orElseThrow(() -> invalid("The QuickTime video timing proof requires " + tag + "."));
    }

    private static Optional<Box> optional(List<Box> boxes, String tag) throws UnsupportedSourceException {
        int expected = type(tag);
        var matches = boxes.stream().filter(box -> box.type() == expected).toList();
        if (matches.size() > 1) {
            throw invalid("The QuickTime video timing box " + tag + " is repeated.");
        }
        return matches.stream().findFirst();
    }

    static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("QuickTime video timing inspection interrupted");
        }
    }

    private static UnsupportedSourceException invalid(String message) {
        return refusal(QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS, message);
    }

    private static UnsupportedSourceException refusal(Reason reason, String message) {
        return new UnsupportedSourceException(reason, message);
    }
}
