// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.type;

/** Bounded MP4 sample table for the qualified, unstyled timed text track. */
record Tx3gSampleTable(long clock, List<Sample> samples) {
    static final int MAX_SAMPLES = 3_000;
    private static final long MAX_PAYLOAD_BYTES = 1024 * 1024;
    private static final int MAX_SAMPLE_BYTES = 8192;
    private static final long MAX_MOVIE_BYTES = 16L * 1024 * 1024;
    private static final int MAX_SIBLING_BOXES = 4096;
    private static final Set<Integer> MP4_BRANDS = Set.of(type("isom"), type("mp41"), type("mp42"), type("avc1"));
    // SampleEntry (local reference 1), then the unstyled FFmpeg tx3g default.
    private static final byte[] TEXT_DEFAULTS = HexFormat.of().parseHex(
            "00000000000000010000000001ff000000ff00000000000000000000000000010010ffffffff");
    // FontTableBox payload: one font at index 1, Arial.
    private static final byte[] DEFAULT_FONT = HexFormat.of().parseHex("0001000105417269616c");

    record Sample(long position, int size, long pts, long duration) { }

    static Tx3gSampleTable read(Path source, long trackId) throws IOException, InterruptedException {
        try (var file = new RandomAccessFile(source.toFile(), "r")) {
            return new Reader(file).read(trackId);
        }
    }

    private record ChunkRule(long first, long samples) { }

    private record Reader(RandomAccessFile file) {
        Tx3gSampleTable read(long trackId) throws IOException, InterruptedException {
            var top = boxes(0, file.length());
            var movie = required(top, "moov");
            var data = top.stream().filter(box -> box.type() == type("mdat")).toList();
            if (!MP4_BRANDS.contains((int) uint(required(top, "ftyp"), 0)) || movie.length() > MAX_MOVIE_BYTES
                    || data.isEmpty() || contains(top, "moof")) {
                throw invalid("Timed text requires a bounded non-fragmented MP4 with a qualified brand.");
            }
            var movieChildren = children(movie);
            if (contains(movieChildren, "mvex")) {
                throw invalid("Fragmented MP4 timed text is outside the qualified profile.");
            }
            var media = locateMedia(movieChildren, trackId);
            var mediaChildren = children(media);
            if (uint(required(mediaChildren, "hdlr"), 8) != type("sbtl")) {
                throw invalid("The selected track does not have the qualified subtitle handler.");
            }
            long clock = mediaClock(required(mediaChildren, "mdhd"));
            var information = children(required(mediaChildren, "minf"));
            requireLocalReference(information);
            var table = children(required(information, "stbl"));
            requirePlainDescription(required(table, "stsd"));
            return new Tx3gSampleTable(clock, readSamples(table, data));
        }

        private List<Sample> readSamples(List<IsoMediaBoxes.Box> table, List<IsoMediaBoxes.Box> data)
                throws IOException, InterruptedException {
            if (contains(table, "ctts")) {
                throw invalid("Timed text composition offsets are outside the qualified profile.");
            }
            var sizes = readSizes(required(table, "stsz"));
            var durations = readDurations(required(table, "stts"), sizes);
            var offsets = readOffsets(table, sizes.size());
            var rules = readChunkRules(required(table, "stsc"), offsets.size());
            return listSamples(data, sizes, durations, offsets, rules);
        }

        private IsoMediaBoxes.Box locateMedia(List<IsoMediaBoxes.Box> movieChildren, long trackId)
                throws IOException, InterruptedException {
            IsoMediaBoxes.Box selected = null;
            for (var track : movieChildren) {
                if (track.type() == type("trak")) {
                    var fields = children(track);
                    if (trackId(required(fields, "tkhd")) == trackId) {
                        if (selected != null) {
                            throw invalid("The timed text track identifier is duplicated.");
                        }
                        selected = required(fields, "mdia");
                    }
                }
            }
            if (selected == null) {
                throw invalid("The probed timed text track is absent from the MP4 sample table.");
            }
            return selected;
        }

        private long trackId(IsoMediaBoxes.Box header) throws IOException {
            return switch ((int) (uint(header, 0) >>> 24)) {
                case 0 -> uint(header, 12);
                case 1 -> uint(header, 20);
                default -> throw invalid("The MP4 timed text track header version is outside the qualified profile.");
            };
        }

        private long mediaClock(IsoMediaBoxes.Box header) throws IOException {
            long clock = switch ((int) uint(header, 0)) {
                case 0 -> uint(header, 12);
                case 0x01000000 -> uint(header, 20);
                default -> throw invalid("The MP4 timed text media header version is outside the qualified profile.");
            };
            if (clock == 0) {
                throw invalid("The MP4 timed text track has no valid clock.");
            }
            return clock;
        }

        private void requireLocalReference(List<IsoMediaBoxes.Box> information) throws IOException, InterruptedException {
            var references = required(children(required(information, "dinf")), "dref");
            if (uint(references, 0) != 0 || uint(references, 4) != 1) {
                throw invalid("The MP4 timed text track has an unsupported data reference.");
            }
            var url = singleBox(references, 8, "url ");
            if (url.payloadLength() != 4 || uint(url, 0) != 1) {
                throw invalid("The MP4 timed text track requires a local data reference.");
            }
        }

        private void requirePlainDescription(IsoMediaBoxes.Box description) throws IOException, InterruptedException {
            if (uint(description, 0) != 0 || uint(description, 4) != 1) {
                throw invalid("The MP4 timed text track requires one sample description.");
            }
            var entry = singleBox(description, 8, "tx3g");
            if (!matches(entry, TEXT_DEFAULTS)) {
                throw invalid("The MP4 timed text default presentation is outside the qualified plain text profile.");
            }
            var extensions = boxes(entry.payload() + TEXT_DEFAULTS.length, entry.end());
            var font = required(extensions, "ftab");
            if (font.payloadLength() != DEFAULT_FONT.length || !matches(font, DEFAULT_FONT)) {
                throw invalid("The MP4 timed text default font table is outside the qualified profile.");
            }
            if (extensions.size() > 1 && (extensions.size() != 2 || required(extensions, "btrt").payloadLength() != 12)) {
                throw invalid("The MP4 timed text sample description has an unsupported extension.");
            }
        }

        private boolean matches(IsoMediaBoxes.Box box, byte[] prefix) throws IOException {
            if (box.payloadLength() < prefix.length) {
                return false;
            }
            byte[] actual = new byte[prefix.length];
            file.seek(box.payload());
            file.readFully(actual);
            return Arrays.equals(actual, prefix);
        }

        private List<Integer> readSizes(IsoMediaBoxes.Box sizes) throws IOException, InterruptedException {
            long fixed = uint(sizes, 4);
            int count = requireCount(sizes, 8, MAX_SAMPLES, fixed == 0 ? 4 : 0);
            var result = new ArrayList<Integer>(count);
            long bytes = 0;
            for (int index = 0; index < count; index++) {
                checkCancelled();
                long size = fixed != 0 ? fixed : uint(sizes, 12L + index * 4L);
                bytes += size;
                if (size < 2 || size > MAX_SAMPLE_BYTES || bytes > MAX_PAYLOAD_BYTES) {
                    throw invalid("The MP4 timed text track exceeds the qualified sample or payload size.");
                }
                result.add(Math.toIntExact(size));
            }
            return result;
        }

        private List<Long> readDurations(IsoMediaBoxes.Box timing, List<Integer> sizes)
                throws IOException, InterruptedException {
            int count = requireCount(timing, 4, sizes.size(), 8);
            var result = new ArrayList<Long>(sizes.size());
            for (int index = 0; index < count; index++) {
                checkCancelled();
                long samples = uint(timing, 8L + index * 8L);
                long delta = uint(timing, 12L + index * 8L);
                requireTimingRange(sizes, result.size(), samples, delta);
                for (long sample = 0; sample < samples; sample++) {
                    result.add(delta);
                }
            }
            if (result.size() != sizes.size()) {
                throw invalid("The MP4 timed text timing table omits samples.");
            }
            return result;
        }

        private static void requireTimingRange(List<Integer> sizes, int before, long samples, long delta)
                throws IOException {
            if (samples == 0 || samples > sizes.size() - before
                    || (delta == 0 && (samples != 1 || before != sizes.size() - 1 || sizes.getLast() != 2))) {
                throw invalid("The MP4 timed text timing table does not match the sample count or durations.");
            }
        }

        private List<Long> readOffsets(List<IsoMediaBoxes.Box> table, int sampleCount)
                throws IOException, InterruptedException {
            var offsets = table.stream().filter(box -> box.type() == type("stco") || box.type() == type("co64")).toList();
            if (offsets.size() != 1) {
                throw invalid("The MP4 timed text track requires one chunk offset table.");
            }
            var box = offsets.getFirst();
            boolean wide = box.type() == type("co64");
            int width = wide ? Long.BYTES : Integer.BYTES;
            int count = requireCount(box, 4, sampleCount, width);
            var result = new ArrayList<Long>(count);
            file.seek(box.payload() + 8);
            for (int index = 0; index < count; index++) {
                checkCancelled();
                result.add(wide ? file.readLong() : Integer.toUnsignedLong(file.readInt()));
            }
            return result;
        }

        private List<ChunkRule> readChunkRules(IsoMediaBoxes.Box chunks, int chunkCount)
                throws IOException, InterruptedException {
            int entryCount = requireCount(chunks, 4, chunkCount, 12);
            var result = new ArrayList<ChunkRule>(entryCount);
            long last = 0;
            for (int index = 0; index < entryCount; index++) {
                checkCancelled();
                long first = uint(chunks, 8L + index * 12L);
                long samples = uint(chunks, 12L + index * 12L);
                long description = uint(chunks, 16L + index * 12L);
                if (first <= last || first > chunkCount || samples == 0 || description != 1) {
                    throw invalid("The MP4 timed text chunk rules are outside the qualified profile.");
                }
                last = first;
                result.add(new ChunkRule(first, samples));
            }
            if (result.getFirst().first() != 1) {
                throw invalid("The MP4 timed text chunk table omits its first chunk.");
            }
            return result;
        }

        private static List<Sample> listSamples(List<IsoMediaBoxes.Box> data, List<Integer> sizes, List<Long> durations,
                                                List<Long> offsets, List<ChunkRule> rules)
                throws IOException, InterruptedException {
            var samples = new ArrayList<Sample>(sizes.size());
            int rule = 0;
            long pts = 0;
            long previousEnd = 0;
            for (int chunk = 1; chunk <= offsets.size(); chunk++) {
                if (rule + 1 < rules.size() && rules.get(rule + 1).first() == chunk) {
                    rule++;
                }
                long count = rules.get(rule).samples();
                if (count > sizes.size() - samples.size()) {
                    throw invalid("The MP4 timed text chunks claim too many samples.");
                }
                long offset = offsets.get(chunk - 1);
                for (int index = 0; index < count; index++) {
                    checkCancelled();
                    int size = sizes.get(samples.size());
                    long duration = durations.get(samples.size());
                    requireMediaBytes(data, offset, size, previousEnd);
                    samples.add(new Sample(offset, size, pts, duration));
                    offset += size;
                    previousEnd = offset;
                    pts += duration;
                }
            }
            if (samples.size() != sizes.size()) {
                throw invalid("The MP4 timed text chunks omit samples.");
            }
            return List.copyOf(samples);
        }

        private static void requireMediaBytes(List<IsoMediaBoxes.Box> data, long offset, int size, long previousEnd)
                throws IOException {
            if (offset < previousEnd || data.stream().noneMatch(box ->
                    offset >= box.payload() && offset <= box.end() && size <= box.end() - offset)) {
                throw invalid("An MP4 timed text sample lies outside media data or overlaps an earlier sample.");
            }
        }

        private int requireCount(IsoMediaBoxes.Box box, int offset, int maximum, int width) throws IOException {
            long count = uint(box, offset);
            if (uint(box, 0) != 0 || count == 0 || count > maximum
                    || box.payloadLength() != offset + Integer.BYTES + count * width) {
                throw invalid("An MP4 timed text sample table exceeds its limits or is incomplete.");
            }
            return Math.toIntExact(count);
        }

        private long uint(IsoMediaBoxes.Box box, long offset) throws IOException {
            if (offset > box.payloadLength() - Integer.BYTES) {
                throw invalid("An MP4 timed text field is truncated.");
            }
            file.seek(box.payload() + offset);
            return Integer.toUnsignedLong(file.readInt());
        }

        private IsoMediaBoxes.Box singleBox(IsoMediaBoxes.Box outer, long header, String name)
                throws IOException, InterruptedException {
            var nested = boxes(outer.payload() + header, outer.end());
            if (nested.size() != 1) {
                throw invalid("An MP4 timed text field requires one contained box.");
            }
            return required(nested, name);
        }

        private List<IsoMediaBoxes.Box> children(IsoMediaBoxes.Box box) throws IOException, InterruptedException {
            return boxes(box.payload(), box.end());
        }

        private List<IsoMediaBoxes.Box> boxes(long start, long end) throws IOException, InterruptedException {
            var result = new ArrayList<IsoMediaBoxes.Box>();
            for (long offset = start; offset < end; ) {
                checkCancelled();
                if (result.size() == MAX_SIBLING_BOXES) {
                    throw invalid("The MP4 timed text track exceeds the number of qualified boxes.");
                }
                var box = IsoMediaBoxes.header(file, offset, end);
                result.add(box);
                offset = box.end();
            }
            return result;
        }
    }

    private static boolean contains(List<IsoMediaBoxes.Box> boxes, String name) {
        return boxes.stream().anyMatch(box -> box.type() == type(name));
    }

    private static IsoMediaBoxes.Box required(List<IsoMediaBoxes.Box> boxes, String name) throws IOException {
        var matches = boxes.stream().filter(box -> box.type() == type(name)).toList();
        if (matches.size() != 1) {
            throw invalid("A required MP4 timed text box is absent or duplicated: " + name);
        }
        return matches.getFirst();
    }

    private static IOException invalid(String message) {
        return new IsoMediaBoxes.InvalidBox(message);
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("MP4 timed text sample table inspection cancelled");
        }
    }
}
