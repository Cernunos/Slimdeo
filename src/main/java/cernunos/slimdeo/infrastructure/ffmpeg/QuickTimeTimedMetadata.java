// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.Box;

import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.type;

/** Preserves sample descriptions, timing tables, edits and track references as a raw movie box. */
final class QuickTimeTimedMetadata {
    static final String ARCHIVE_ENTRY = "source-quicktime-moov.movbox";
    static final String MP4_ARCHIVE_ENTRY = "source-mp4-moov.mp4box";

    private static final long MAX_MOVIE_BYTES = 16L * 1024 * 1024;
    private static final long MAX_PAYLOAD_BYTES = 16L * 1024 * 1024;
    private static final long MAX_SAMPLE_BYTES = 1024 * 1024;
    private static final long MAX_SAMPLES = 100_000;
    private static final int MAX_SIBLING_BOXES = 4096;
    private static final int REQUIRED_METADATA_TRACKS = 2;
    private static final Set<Integer> MP4_BRANDS = Set.of(type("isom"), type("mp41"), type("mp42"));
    private static final int FTYP = type("ftyp");
    private static final int MDAT = type("mdat");
    private static final int MOOV = type("moov");
    private static final int MOOF = type("moof");
    private static final int MVEX = type("mvex");
    private static final int TRAK = type("trak");
    private static final int EDTS = type("edts");

    private final TimedMetadataProfile profile;
    private final Map<Long, MetadataTrack> tracks;
    private final List<Box> mediaData;
    private final byte[] movieBox;

    private QuickTimeTimedMetadata(TimedMetadataProfile profile, Map<Long, MetadataTrack> tracks, List<Box> mediaData,
                                   byte[] movieBox) {
        this.profile = profile;
        this.tracks = Map.copyOf(tracks);
        this.mediaData = List.copyOf(mediaData);
        this.movieBox = movieBox;
    }

    static QuickTimeTimedMetadata read(Path source) throws IOException, InterruptedException {
        return read(source, TimedMetadataProfile.QUICKTIME_MEBX);
    }

    static QuickTimeTimedMetadata read(Path source, TimedMetadataProfile profile) throws IOException, InterruptedException {
        try (var file = new RandomAccessFile(source.toFile(), "r")) {
            var top = boxes(file, 0, file.length());
            var movie = required(top, MOOV);
            var fileType = required(top, FTYP);
            var mediaData = top.stream().filter(box -> box.type() == MDAT).toList();
            if (!qualifiedBrand(readUint(file, fileType, 0), profile) || movie.length() > MAX_MOVIE_BYTES
                    || mediaData.isEmpty() || contains(top, MOOF)) {
                throw invalid(profile == TimedMetadataProfile.QUICKTIME_MEBX
                        ? "Boxed timed metadata requires a bounded non-fragmented QuickTime movie."
                        : "Text timed metadata requires a bounded non-fragmented MP4 with a qualified brand.");
            }
            var movieChildren = children(file, movie);
            if (contains(movieChildren, MVEX)) {
                throw invalid("Fragmented timed metadata is not qualified.");
            }
            var tracks = readTracks(file, movieChildren, profile);
            checkCancelled();
            byte[] movieBytes = new byte[Math.toIntExact(movie.length())];
            file.seek(movie.offset());
            file.readFully(movieBytes);
            checkCancelled();
            return new QuickTimeTimedMetadata(profile, tracks, mediaData, movieBytes);
        } catch (IsoMediaBoxes.InvalidBox failure) {
            throw profile.ineligible(failure.getMessage(), failure);
        }
    }

    TimedMetadataProfile profile() {
        return profile;
    }

    Map<Long, Long> sampleCounts() {
        return tracks.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> entry.getValue().sampleCount()));
    }

    Map<Long, MettSampleDescription> mettDescriptions() {
        return tracks.entrySet().stream().filter(entry -> entry.getValue().mett().isPresent())
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> entry.getValue().mett().orElseThrow()));
    }

    boolean containsMediaBytes(long position, long size) {
        return size > 0 && mediaData.stream()
                .anyMatch(data -> position >= data.payload() && position <= data.end() && size <= data.end() - position);
    }

    void addTo(ZipOutputStream zip) throws IOException, InterruptedException {
        var entry = new ZipEntry(profile == TimedMetadataProfile.QUICKTIME_MEBX ? ARCHIVE_ENTRY : MP4_ARCHIVE_ENTRY);
        entry.setTime(0L);
        zip.putNextEntry(entry);
        int bufferSize = 64 * 1024;
        for (int position = 0; position < movieBox.length; position += bufferSize) {
            checkCancelled();
            zip.write(movieBox, position, Math.min(bufferSize, movieBox.length - position));
        }
        zip.closeEntry();
    }

    private static boolean qualifiedBrand(long code, TimedMetadataProfile profile) {
        return profile == TimedMetadataProfile.QUICKTIME_MEBX ? code == type("qt  ") : MP4_BRANDS.contains((int) code);
    }

    private static Map<Long, MetadataTrack> readTracks(RandomAccessFile file, List<Box> movieChildren,
                                                       TimedMetadataProfile profile)
            throws IOException, InterruptedException {
        var tracks = new HashMap<Long, MetadataTrack>();
        var trackIds = new HashSet<Long>();
        var budget = new SampleBudget();
        for (Box track : movieChildren) {
            if (track.type() != TRAK) {
                continue;
            }
            var trackChildren = children(file, track);
            long trackId = readTrackId(file, required(trackChildren, type("tkhd")));
            if (trackId == 0 || !trackIds.add(trackId)) {
                throw invalid("The movie has an absent or duplicate track identifier.");
            }
            var metadata = readTimedTrack(file, required(trackChildren, type("mdia")), budget, profile);
            if (metadata.isPresent()) {
                checkEdits(file, trackChildren);
                tracks.put(trackId, metadata.orElseThrow());
            }
        }
        if (tracks.size() != REQUIRED_METADATA_TRACKS) {
            throw invalid("The profile requires exactly two qualified timed metadata tracks.");
        }
        if (profile == TimedMetadataProfile.PIXEL_METT) {
            MettSampleDescription.requireQualifiedPair(tracks.values().stream().map(t -> t.mett().orElseThrow()).toList());
        }
        return tracks;
    }

    private static long readTrackId(RandomAccessFile file, Box header) throws IOException {
        return switch ((int) (readUint(file, header, 0) >>> 24)) {
            case 0 -> readUint(file, header, 12);
            case 1 -> readUint(file, header, 20);
            default -> throw invalid("The QuickTime track header version is not qualified.");
        };
    }

    private static Optional<MetadataTrack> readTimedTrack(RandomAccessFile file, Box media, SampleBudget budget,
                                                          TimedMetadataProfile profile)
            throws IOException, InterruptedException {
        var mediaChildren = children(file, media);
        var handler = required(mediaChildren, type("hdlr"));
        if (readUint(file, handler, 8) != type("meta")) {
            return Optional.empty();
        }
        var information = children(file, required(mediaChildren, type("minf")));
        var table = children(file, required(information, type("stbl")));
        var description = required(table, type("stsd"));
        requireVersionZero(file, description);
        long entryCount = readUint(file, description, 4);
        var entries = boxes(file, description.payload() + 8, description.end());
        if (entryCount != 1 || entries.size() != 1 || entries.getFirst().type() != type(profile.tag())) {
            throw invalid("The timed metadata sample description is outside the qualified profile.");
        }
        var entry = entries.getFirst();
        Optional<MettSampleDescription> mett = Optional.empty();
        if (profile == TimedMetadataProfile.QUICKTIME_MEBX) {
            required(information, type("gmhd"));
            checkKeys(file, entry);
        } else {
            requireVersionZero(file, required(information, type("nmhd")));
            checkMediaClock(file, required(mediaChildren, type("mdhd")));
            mett = Optional.of(MettSampleDescription.read(file, entry));
        }
        checkLocalDataReference(file, information);
        long count = readSampleSizes(file, required(table, type("stsz")), budget);
        checkSampleTimes(file, required(table, type("stts")), count);
        if (mett.isPresent()) {
            checkChunkOffsets(file, table, count);
        }
        return Optional.of(new MetadataTrack(count, mett));
    }

    private static void checkMediaClock(RandomAccessFile file, Box header) throws IOException {
        int offset = switch ((int) readUint(file, header, 0)) {
            case 0 -> 12;
            case 0x01000000 -> 20;
            default -> throw invalid("The MP4 timed metadata media header version is not qualified.");
        };
        if (readUint(file, header, offset) == 0) {
            throw invalid("The MP4 timed metadata has no valid media timescale.");
        }
    }

    private static void checkChunkOffsets(RandomAccessFile file, List<Box> table, long samples) throws IOException {
        int offset32 = type("stco");
        int offset64 = type("co64");
        var offsets = table.stream().filter(box -> box.type() == offset32 || box.type() == offset64).toList();
        if (offsets.size() != 1) {
            throw invalid("The MP4 timed metadata requires one chunk offset table.");
        }
        var chunks = offsets.getFirst();
        requireVersionZero(file, chunks);
        long count = readUint(file, chunks, 4);
        int width = chunks.type() == offset64 ? Long.BYTES : Integer.BYTES;
        if (count == 0 || count > samples || chunks.payloadLength() != 8 + count * width) {
            throw invalid("The MP4 timed metadata chunk offset table is incomplete.");
        }
    }

    private static void checkKeys(RandomAccessFile file, Box sample) throws IOException, InterruptedException {
        if (readUint(file, sample, 0) != 0 || readUint(file, sample, 4) != 1) {
            throw invalid("The QuickTime timed metadata sample data reference is not qualified.");
        }
        var keys = required(boxes(file, sample.payload() + 8, sample.end()), type("keys"));
        boolean found = false;
        for (Box key : children(file, keys)) {
            if (key.type() == 0) {
                continue;
            }
            if (key.type() == -1 || required(children(file, key), type("keyd")).payloadLength() <= 4) {
                throw invalid("A QuickTime timed metadata key declaration is incomplete.");
            }
            found = true;
        }
        if (!found) {
            throw invalid("The QuickTime timed metadata lacks a declared key.");
        }
    }

    private static void checkLocalDataReference(RandomAccessFile file, List<Box> information)
            throws IOException, InterruptedException {
        var dataInfo = children(file, required(information, type("dinf")));
        var reference = required(dataInfo, type("dref"));
        requireVersionZero(file, reference);
        long count = readUint(file, reference, 4);
        var entries = boxes(file, reference.payload() + 8, reference.end());
        if (count != 1 || entries.size() != 1) {
            throw invalid("The QuickTime timed metadata must have one local data reference.");
        }
        var entry = entries.getFirst();
        if ((entry.type() != type("alis") && entry.type() != type("url ")) || readUint(file, entry, 0) != 1
                || entry.payloadLength() != 4) {
            throw invalid("The QuickTime timed metadata refers to external or unsupported media data.");
        }
    }

    private static void checkEdits(RandomAccessFile file, List<Box> track) throws IOException, InterruptedException {
        if (!contains(track, EDTS)) {
            return;
        }
        var edits = required(children(file, required(track, EDTS)), type("elst"));
        boolean wide = switch ((int) readUint(file, edits, 0)) {
            case 0 -> false;
            case 0x01000000 -> true;
            default -> throw invalid("The QuickTime timed metadata edit list version is not qualified.");
        };
        long count = readUint(file, edits, 4);
        int entryBytes = wide ? 20 : 12;
        if (count == 0 || count > 2 || edits.payloadLength() != 8 + count * entryBytes) {
            throw invalid("The QuickTime timed metadata requires one media edit and at most one leading empty edit.");
        }
        if (count == 2) {
            checkEdit(file, wide, true);
        }
        checkEdit(file, wide, false);
    }

    private static void checkEdit(RandomAccessFile file, boolean wide, boolean empty) throws IOException {
        long duration = wide ? file.readLong() : Integer.toUnsignedLong(file.readInt());
        long mediaStart = wide ? file.readLong() : file.readInt();
        int rate = file.readInt();
        boolean validStart = empty ? mediaStart == -1 : mediaStart >= 0;
        if (duration <= 0 || !validStart || rate != 0x00010000) {
            throw invalid("A QuickTime timed metadata edit has an unsupported start, duration or rate.");
        }
    }

    private static long readSampleSizes(RandomAccessFile file, Box sizes, SampleBudget budget)
            throws IOException, InterruptedException {
        requireVersionZero(file, sizes);
        long fixedSize = readUint(file, sizes, 4);
        long count = readUint(file, sizes, 8);
        long sizeEntries = fixedSize == 0 ? count : 0;
        if (count == 0 || sizes.payloadLength() != 12 + sizeEntries * 4) {
            throw invalid("The QuickTime timed metadata sample sizes are incomplete.");
        }
        budget.addSamples(count);
        if (fixedSize != 0) {
            budget.addPayload(fixedSize, count);
            return count;
        }
        for (long index = 0; index < sizeEntries; index++) {
            checkCancelled();
            budget.addPayload(Integer.toUnsignedLong(file.readInt()), 1);
        }
        return count;
    }

    private static void checkSampleTimes(RandomAccessFile file, Box times, long expectedCount)
            throws IOException, InterruptedException {
        requireVersionZero(file, times);
        long entries = readUint(file, times, 4);
        if (entries == 0 || times.payloadLength() != 8 + entries * 8) {
            throw invalid("The QuickTime timed metadata timing table is incomplete.");
        }
        long count = 0;
        for (long index = 0; index < entries; index++) {
            checkCancelled();
            long samples = Integer.toUnsignedLong(file.readInt());
            long delta = Integer.toUnsignedLong(file.readInt());
            if (samples == 0 || delta == 0 || samples > expectedCount - count) {
                throw invalid("The QuickTime timed metadata timing table does not match the sample count.");
            }
            count += samples;
        }
        if (count != expectedCount) {
            throw invalid("The QuickTime timed metadata timing table does not match the sample count.");
        }
    }

    private static void requireVersionZero(RandomAccessFile file, Box box) throws IOException {
        if (readUint(file, box, 0) != 0) {
            throw invalid("A QuickTime timed metadata table has an unsupported version or flags.");
        }
    }

    private static long readUint(RandomAccessFile file, Box box, long offset) throws IOException {
        if (offset > box.payloadLength() - Integer.BYTES) {
            throw invalid("A QuickTime timed metadata field is truncated.");
        }
        file.seek(box.payload() + offset);
        return Integer.toUnsignedLong(file.readInt());
    }

    private static List<Box> children(RandomAccessFile file, Box box) throws IOException, InterruptedException {
        return boxes(file, box.payload(), box.end());
    }

    private static List<Box> boxes(RandomAccessFile file, long start, long end) throws IOException, InterruptedException {
        var result = new ArrayList<Box>();
        for (long offset = start; offset < end; ) {
            checkCancelled();
            if (result.size() == MAX_SIBLING_BOXES) {
                throw invalid("The QuickTime movie exceeds the supported number of boxes.");
            }
            Box box = IsoMediaBoxes.header(file, offset, end);
            result.add(box);
            offset = box.end();
        }
        return result;
    }

    private static Box required(List<Box> boxes, int type) throws IsoMediaBoxes.InvalidBox {
        var matches = boxes.stream().filter(box -> box.type() == type).toList();
        if (matches.size() != 1) {
            throw invalid("A required QuickTime metadata box is missing or duplicated.");
        }
        return matches.getFirst();
    }

    private static boolean contains(List<Box> boxes, int type) {
        return boxes.stream().anyMatch(box -> box.type() == type);
    }

    private static IsoMediaBoxes.InvalidBox invalid(String message) {
        return new IsoMediaBoxes.InvalidBox(message);
    }

    private record MetadataTrack(long sampleCount, Optional<MettSampleDescription> mett) { }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("QuickTime timed metadata processing cancelled");
        }
    }

    private static final class SampleBudget {
        private long sampleCount;
        private long payloadBytes;

        private void addSamples(long count) throws IsoMediaBoxes.InvalidBox {
            sampleCount += count;
            if (sampleCount > MAX_SAMPLES) {
                throw invalid("The QuickTime timed metadata exceeds the total sample count limit.");
            }
        }

        private void addPayload(long size, long count) throws IsoMediaBoxes.InvalidBox {
            if (size == 0 || size > MAX_SAMPLE_BYTES) {
                throw invalid("A QuickTime timed metadata sample exceeds the size limit or is empty.");
            }
            payloadBytes += size * count;
            if (payloadBytes > MAX_PAYLOAD_BYTES) {
                throw invalid("The QuickTime timed metadata exceeds the total sample size limit.");
            }
        }
    }
}
