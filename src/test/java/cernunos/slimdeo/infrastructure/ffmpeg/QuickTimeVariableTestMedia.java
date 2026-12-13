// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A synthetic change to the video sample table keeps the actual media bytes and the audio clock unchanged. */
final class QuickTimeVariableTestMedia {
    enum Variant { VARIABLE, QUASI_CONSTANT, DUPLICATE_TIMESTAMPS, GAP_IN_PRESENTATION, MISSING_LAST_DURATION }

    enum FractionalVariant { TIE_EVEN, CUMULATIVE_DRIFT, DUPLICATE_TIMESTAMPS, MISSING_LAST_DURATION, PARTIAL_EDIT }

    static final int FRACTIONAL_FRAME_COUNT = 92;
    private static final int[] DURATIONS = {
            20, 40, 25, 35, 18, 42, 20, 40, 25, 35, 18, 42,
            20, 40, 25, 35, 18, 42, 20, 40, 25, 35, 24, 36
    };
    private static final Duration TIMEOUT = Duration.ofMinutes(2);
    private static final BigDecimal TOLERANCE = new BigDecimal("0.001");
    private final Path directory;

    QuickTimeVariableTestMedia(Path directory) {
        this.directory = directory;
    }

    Path source(String name, Variant variant) throws IOException {
        Path output = new QuickTimeDisplayTestMedia(directory).source(name);
        int[] durations = DURATIONS.clone();
        if (variant == Variant.QUASI_CONSTANT) {
            Arrays.fill(durations, 30);
            durations[0] = 31;
            durations[1] = 31;
        } else if (variant == Variant.MISSING_LAST_DURATION) {
            durations[0] += durations[durations.length - 1];
            durations[durations.length - 1] = 0;
        }
        rewriteTiming(output, durations, presentationOffsets(variant), (source, changed, movie, video, media) -> {
            if (variant == Variant.QUASI_CONSTANT) {
                extendQuasiConstantHeaders(source, changed, movie, video, media);
            }
        });
        return output;
    }

    Path fractionalSource(String name, FractionalVariant variant) throws IOException {
        Path output = new QuickTimeDisplayTestMedia(directory).source(name, "quicktime-fractional.mov.gz.b64");
        int[] durations = new int[FRACTIONAL_FRAME_COUNT];
        Arrays.fill(durations, 20);
        durations[23] = 21;
        // Both half-ties round to even ticks, so the two long intervals are 49 images apart.
        durations[72] = 21;
        if (variant == FractionalVariant.CUMULATIVE_DRIFT) {
            durations[72] = 20;
            durations[24] = 21;
        } else if (variant == FractionalVariant.MISSING_LAST_DURATION) {
            durations[durations.length - 1] = 0;
        }
        byte[] presentation = variant == FractionalVariant.DUPLICATE_TIMESTAMPS
                ? secondPresentationOffset(FRACTIONAL_FRAME_COUNT, -20) : new byte[0];
        rewriteTiming(output, durations, presentation, (source, changed, movie, video, media) -> {
            if (variant == FractionalVariant.PARTIAL_EDIT) {
                int edit = editOffset(source, video);
                changed.putInt(edit + 8, changed.getInt(edit + 8) - 1);
            }
        });
        return output;
    }

    private static void rewriteTiming(Path output, int[] durations, byte[] presentation, HeaderMutation mutation)
            throws IOException {
        byte[] source = Files.readAllBytes(output);
        var root = new Box(0, source.length, 0);
        Box movie = child(source, root, "moov");
        Box video = child(source, movie, "trak");
        Box media = child(source, video, "mdia");
        Box information = child(source, media, "minf");
        Box table = child(source, information, "stbl");
        Box timing = child(source, table, "stts");
        byte[] decode = timingBox("stts", durations);
        int delta = decode.length + presentation.length - timing.size();
        var changed = ByteBuffer.allocate(source.length + delta);
        changed.put(source, 0, timing.start()).put(decode).put(presentation)
                .put(source, timing.end(), source.length - timing.end());
        for (Box ancestor : List.of(movie, video, media, information, table)) {
            changed.putInt(ancestor.start(), ancestor.size() + delta);
        }
        mutation.update(source, changed, movie, video, media);
        Files.write(output, changed.array());
    }

    private static void extendQuasiConstantHeaders(byte[] bytes, ByteBuffer replacement, Box movie, Box video, Box media) {
        // These version-zero headers precede the replaced sample table and keep their original positions.
        int mediaHeader = child(bytes, media, "mdhd").start() + 8;
        int movieHeader = child(bytes, movie, "mvhd").start() + 8;
        int trackHeader = child(bytes, video, "tkhd").start() + 8;
        int edit = editOffset(bytes, video);
        replacement.putInt(mediaHeader + 16, 722);
        replacement.putInt(movieHeader + 16, 1203);
        replacement.putInt(trackHeader + 20, 1203);
        replacement.putInt(edit + 8, 1203);
    }

    private static int editOffset(byte[] bytes, Box track) {
        return child(bytes, child(bytes, track, "edts"), "elst").start() + 8;
    }

    private static byte[] presentationOffsets(Variant variant) {
        int offset = switch (variant) {
            case DUPLICATE_TIMESTAMPS -> 40;
            case GAP_IN_PRESENTATION -> 50;
            default -> 0;
        };
        return offset == 0 ? new byte[0] : secondPresentationOffset(DURATIONS.length, offset);
    }

    private static byte[] secondPresentationOffset(int count, int offset) {
        int[] offsets = new int[count];
        offsets[1] = offset;
        byte[] box = timingBox("ctts", offsets);
        if (offset < 0) {
            box[8] = 1; // Version 1 offsets are signed.
        }
        return box;
    }

    private static byte[] timingBox(String kind, int[] ticks) {
        int size = 16 + 8 * ticks.length;
        var bytes = ByteBuffer.allocate(size);
        bytes.putInt(size).put(kind.getBytes(StandardCharsets.US_ASCII)).putInt(0).putInt(ticks.length);
        for (int tick : ticks) {
            bytes.putInt(1).putInt(tick);
        }
        return bytes.array();
    }

    private static Box child(byte[] bytes, Box parent, String type) {
        var buffer = ByteBuffer.wrap(bytes);
        for (int offset = parent.start() + parent.header(); offset + 8 <= parent.end();) {
            int size = buffer.getInt(offset);
            assertTrue(size >= 8 && size <= parent.end() - offset);
            if (type.equals(new String(bytes, offset + 4, 4, StandardCharsets.US_ASCII))) {
                return new Box(offset, size, 8);
            }
            offset += size;
        }
        throw new AssertionError("Missing fixture box " + type);
    }

    BigDecimal audioOffset(Path file) throws Exception {
        var output = MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-select_streams", "a:0",
                "-show_frames", "-show_streams", "-show_entries", "stream=time_base:frame=pts", "-of", "xml",
                "-i", file.toString()), TIMEOUT);
        try (var streams = new ProbeRows(output, "stream"); var frames = new ProbeRows(output, "frame")) {
            var clock = FfmpegTimestamps.timeBase(streams.next());
            return timestamp(frames.next().number("pts"), clock).subtract(packets(file).getFirst().start());
        }
    }

    List<Timing> packets(Path file) throws Exception {
        var output = MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-select_streams", "v:0",
                "-show_packets", "-show_streams", "-show_entries", "stream=time_base:packet=pts,duration", "-of", "xml",
                "-i", file.toString()), TIMEOUT);
        List<Timing> times = new ArrayList<>();
        try (var rows = new ProbeRows(output, "stream")) {
            BigDecimal clock = FfmpegTimestamps.timeBase(rows.next());
            try (var packets = new ProbeRows(output, "packet")) {
                for (ProbeRows.Row packet; (packet = packets.next()) != null;) {
                    times.add(new Timing(timestamp(packet.number("pts"), clock), timestamp(packet.number("duration"), clock)));
                }
            }
        }
        return List.copyOf(times);
    }

    void assertPacketTimes(Path source, Path candidate) throws Exception {
        assertPacketTimes(source, candidate, DURATIONS.length);
    }

    void assertPacketTimes(Path source, Path candidate, int frameCount) throws Exception {
        var expected = packets(source);
        var actual = packets(candidate);
        assertEquals(frameCount, actual.size());
        assertEquals(expected.size(), actual.size());
        for (int index = 0; index < expected.size(); index++) {
            Timing input = expected.get(index);
            Timing output = actual.get(index);
            assertAtMostTolerance(input.start().subtract(expected.getFirst().start()),
                    output.start().subtract(actual.getFirst().start()));
            assertAtMostTolerance(input.duration(), output.duration());
            assertAtMostTolerance(input.end().subtract(expected.getFirst().start()), output.end().subtract(actual.getFirst().start()));
        }
    }

    private static BigDecimal timestamp(long ticks, BigDecimal clock) {
        return FfmpegTimestamps.time(ticks, clock).setScale(9, RoundingMode.HALF_UP);
    }

    private static void assertAtMostTolerance(BigDecimal before, BigDecimal after) {
        assertTrue(after.subtract(before).abs().compareTo(TOLERANCE) <= 0, () -> before + " differs from " + after);
    }

    record Timing(BigDecimal start, BigDecimal duration) {
        BigDecimal end() {
            return start.add(duration);
        }
    }

    private record Box(int start, int size, int header) {
        int end() {
            return start + size;
        }
    }

    @FunctionalInterface
    private interface HeaderMutation {
        void update(byte[] source, ByteBuffer replacement, Box movie, Box video, Box media);
    }
}
