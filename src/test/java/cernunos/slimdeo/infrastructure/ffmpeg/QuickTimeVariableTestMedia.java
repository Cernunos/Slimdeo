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
        byte[] source = Files.readAllBytes(output);
        var root = new Box(0, source.length, 0);
        Box movie = child(source, root, "moov");
        Box video = child(source, movie, "trak");
        Box media = child(source, video, "mdia");
        Box information = child(source, media, "minf");
        Box table = child(source, information, "stbl");
        Box timing = child(source, table, "stts");
        int[] durations = DURATIONS.clone();
        if (variant == Variant.QUASI_CONSTANT) {
            Arrays.fill(durations, 30);
            durations[0] = 31;
            durations[1] = 31;
        } else if (variant == Variant.MISSING_LAST_DURATION) {
            durations[0] += durations[durations.length - 1];
            durations[durations.length - 1] = 0;
        }
        byte[] decode = timingBox("stts", durations);
        byte[] presentation = presentationOffsets(variant);
        int delta = decode.length + presentation.length - timing.size();
        var changed = ByteBuffer.allocate(source.length + delta);
        changed.put(source, 0, timing.start()).put(decode).put(presentation)
                .put(source, timing.end(), source.length - timing.end());
        for (Box ancestor : List.of(movie, video, media, information, table)) {
            changed.putInt(ancestor.start(), ancestor.size() + delta);
        }
        if (variant == Variant.QUASI_CONSTANT) {
            extendQuasiConstantHeaders(source, changed, movie, video, media);
        }
        Files.write(output, changed.array());
        return output;
    }

    private static void extendQuasiConstantHeaders(byte[] bytes, ByteBuffer replacement, Box movie, Box video, Box media) {
        // These version-zero headers precede the replaced sample table and keep their original positions.
        int mediaHeader = child(bytes, media, "mdhd").start() + 8;
        int movieHeader = child(bytes, movie, "mvhd").start() + 8;
        int trackHeader = child(bytes, video, "tkhd").start() + 8;
        int edit = child(bytes, child(bytes, video, "edts"), "elst").start() + 8;
        replacement.putInt(mediaHeader + 16, 722);
        replacement.putInt(movieHeader + 16, 1203);
        replacement.putInt(trackHeader + 20, 1203);
        replacement.putInt(edit + 8, 1203);
    }

    private static byte[] presentationOffsets(Variant variant) {
        int offset = switch (variant) {
            case DUPLICATE_TIMESTAMPS -> 40;
            case GAP_IN_PRESENTATION -> 50;
            default -> 0;
        };
        if (offset == 0) {
            return new byte[0];
        }
        int[] offsets = new int[DURATIONS.length];
        // Move the second presentation onto the third timestamp, or just beyond it.
        offsets[1] = offset;
        return timingBox("ctts", offsets);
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
        var expected = packets(source);
        var actual = packets(candidate);
        assertEquals(DURATIONS.length, actual.size());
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
}
