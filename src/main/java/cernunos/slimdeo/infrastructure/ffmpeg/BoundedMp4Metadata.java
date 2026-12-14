// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.AnalysisBudgetExceededException;
import cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.Box;

import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.type;

/** Reads structural bounds without scanning the media payload. */
final class BoundedMp4Metadata {
    static final int PREFIX_PACKETS = 128;
    static final int DISCOVERY_PACKETS = 32;
    private static final Duration LONG_VIDEO = Duration.ofMinutes(2);
    private static final long LARGE_VIDEO_BYTES = 1024L * 1024 * 1024;
    private static final long MEBIBYTE = 1024L * 1024;
    private static final long MAX_MOVIE_BYTES = 8 * MEBIBYTE;
    private static final long MAX_PREFIX_SAMPLE_BYTES = 32 * MEBIBYTE;
    private static final int MAX_BOXES_PER_LEVEL = 256;
    private static final int VIDEO_HANDLER = type("vide");
    private static final int AUDIO_HANDLER = type("soun");

    private BoundedMp4Metadata() { }

    static Optional<Duration> inspect(Path source) throws IOException, InterruptedException {
        try (var file = new RandomAccessFile(source.toFile(), "r")) {
            long length = file.length();
            if (length < 16 || file.readInt() < 16 || file.readInt() != type("ftyp")
                    || file.readInt() == type("qt  ")) {
                return Optional.empty();
            }
            List<Box> topLevel = boxes(file, 0, length);
            var movie = first(topLevel, "moov");
            if (movie.isEmpty() || first(topLevel, "moof").isPresent()) {
                return Optional.empty();
            }
            return inspectMovie(file, movie.orElseThrow(), length);
        }
    }

    private static Optional<Duration> inspectMovie(RandomAccessFile file, Box movie, long length)
            throws IOException, InterruptedException {
        var movieChildren = children(file, movie);
        if (first(movieChildren, "mvex").isPresent()) {
            return Optional.empty();
        }
        Duration duration = movieDuration(file, required(movieChildren, "mvhd"));
        if (duration.compareTo(LONG_VIDEO) < 0 && length < LARGE_VIDEO_BYTES) {
            return Optional.empty();
        }
        var sizes = qualifiedSampleSizes(file, movieChildren);
        if (sizes.isEmpty()) {
            return Optional.empty();
        }
        if (movie.length() > MAX_MOVIE_BYTES) {
            throw new AnalysisBudgetExceededException("The MP4 movie header exceeds the 8 MiB preflight limit.");
        }
        long prefix = 0;
        for (Box table : sizes.orElseThrow()) {
            prefix += prefixSampleBytes(file, table);
            if (prefix > MAX_PREFIX_SAMPLE_BYTES) {
                throw new AnalysisBudgetExceededException("The declared MP4 sample prefix exceeds 32 MiB.");
            }
        }
        return Optional.of(duration);
    }

    private static Optional<List<Box>> qualifiedSampleSizes(RandomAccessFile file, List<Box> movieChildren)
            throws IOException, InterruptedException {
        var tracks = movieChildren.stream().filter(box -> box.type() == type("trak")).toList();
        if (tracks.size() > 2) {
            return Optional.empty();
        }
        var handlers = new HashSet<Integer>();
        var sizes = new ArrayList<Box>();
        for (Box track : tracks) {
            var media = children(file, required(children(file, track), "mdia"));
            int handler = read32(file, required(media, "hdlr"), 8);
            if ((handler != VIDEO_HANDLER && handler != AUDIO_HANDLER) || !handlers.add(handler)) {
                return Optional.empty();
            }
            var information = children(file, required(media, "minf"));
            var table = children(file, required(information, "stbl"));
            var description = required(table, "stsd");
            if (!singleDescription(file, description, handler == VIDEO_HANDLER ? type("avc1") : type("mp4a"))) {
                return Optional.empty();
            }
            var sampleSizes = first(table, "stsz");
            if (sampleSizes.isEmpty()) {
                // Compact sample-size tables are outside this first bounded profile.
                return Optional.empty();
            }
            sizes.add(sampleSizes.orElseThrow());
        }
        return handlers.contains(VIDEO_HANDLER) ? Optional.of(sizes) : Optional.empty();
    }

    private static boolean singleDescription(RandomAccessFile file, Box descriptions, int expected)
            throws IOException {
        if (read32(file, descriptions, 0) != 0 || read32(file, descriptions, 4) != 1) {
            return false;
        }
        var sample = IsoMediaBoxes.header(file, descriptions.payload() + 8, descriptions.end());
        return sample.type() == expected && sample.end() == descriptions.end();
    }

    private static Duration movieDuration(RandomAccessFile file, Box header) throws IOException {
        int version = read32(file, header, 0) >>> 24;
        int clockOffset = switch (version) {
            case 0 -> 12;
            case 1 -> 20;
            default -> throw new IsoMediaBoxes.InvalidBox("The MP4 movie clock has an unknown version.");
        };
        long clock = Integer.toUnsignedLong(read32(file, header, clockOffset));
        long ticks = Integer.toUnsignedLong(read32(file, header, clockOffset + 4));
        if (version == 1) {
            ticks = (ticks << 32) | Integer.toUnsignedLong(read32(file, header, clockOffset + 8));
        }
        if (clock == 0 || ticks <= 0) {
            return Duration.ZERO;
        }
        return Duration.ofSeconds(ticks / clock, ticks % clock * 1_000_000_000 / clock);
    }

    private static long prefixSampleBytes(RandomAccessFile file, Box sizes) throws IOException {
        long uniform = Integer.toUnsignedLong(read32(file, sizes, 4));
        long samples = Integer.toUnsignedLong(read32(file, sizes, 8));
        if (uniform == 0 && sizes.payloadLength() != 12 + samples * Integer.BYTES) {
            throw new IsoMediaBoxes.InvalidBox("The MP4 sample size table is truncated or inconsistent.");
        }
        int count = (int) Math.min(samples, PREFIX_PACKETS + DISCOVERY_PACKETS);
        if (uniform != 0) {
            return uniform * count;
        }
        long bytes = 0;
        for (int i = 0; i < count; i++) {
            bytes += Integer.toUnsignedLong(file.readInt());
        }
        return bytes;
    }

    private static int read32(RandomAccessFile file, Box box, int offset) throws IOException {
        if (box.payloadLength() < offset + Integer.BYTES) {
            throw new IsoMediaBoxes.InvalidBox("The MP4 metadata field lies outside its box.");
        }
        file.seek(box.payload() + offset);
        return file.readInt();
    }

    private static List<Box> children(RandomAccessFile file, Box box) throws IOException, InterruptedException {
        return boxes(file, box.payload(), box.end());
    }

    private static List<Box> boxes(RandomAccessFile file, long start, long end) throws IOException, InterruptedException {
        var result = new ArrayList<Box>();
        for (long offset = start; offset < end; ) {
            if (Thread.interrupted()) {
                throw new InterruptedException("MP4 preflight cancelled");
            }
            if (result.size() == MAX_BOXES_PER_LEVEL) {
                throw new AnalysisBudgetExceededException("The MP4 box layout exceeds the preflight limit.");
            }
            var box = IsoMediaBoxes.header(file, offset, end);
            result.add(box);
            offset = box.end();
        }
        return result;
    }

    private static Box required(List<Box> boxes, String name) throws IsoMediaBoxes.InvalidBox {
        return first(boxes, name).orElseThrow(() -> new IsoMediaBoxes.InvalidBox("The MP4 is missing its " + name + " box."));
    }

    private static Optional<Box> first(List<Box> boxes, String name) {
        int fourcc = type(name);
        return boxes.stream().filter(box -> box.type() == fourcc).findFirst();
    }
}
