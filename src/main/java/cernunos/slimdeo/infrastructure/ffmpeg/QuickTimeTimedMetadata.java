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
import cernunos.slimdeo.infrastructure.ffmpeg.QuickTimeMetadataSampleTables.SampleBudget;
import cernunos.slimdeo.infrastructure.ffmpeg.QuickTimeMetadataSampleTables.Samples;
import cernunos.slimdeo.infrastructure.ffmpeg.QuickTimeMetadataSampleTables.TerminalSample;

import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.invalid;
import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.readUint;
import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.requireVersionZero;
import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.required;
import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.type;
import static cernunos.slimdeo.infrastructure.ffmpeg.QuickTimeMetadataSampleTables.checkCancelled;

/** Preserves sample descriptions, timing tables, edits and track references as a raw movie box. */
final class QuickTimeTimedMetadata {
    static final String ARCHIVE_ENTRY = "source-quicktime-moov.movbox";
    static final String MP4_ARCHIVE_ENTRY = "source-mp4-moov.mp4box";

    private static final long MAX_MOVIE_BYTES = 16L * 1024 * 1024;
    private static final int MAX_SIBLING_BOXES = 4096;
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
    private final Optional<QuickTimeSynchronizedMetadata> synchronizedTiming;

    private QuickTimeTimedMetadata(TimedMetadataProfile profile, Map<Long, MetadataTrack> tracks, List<Box> mediaData,
                                   byte[] movieBox, Optional<QuickTimeSynchronizedMetadata> synchronizedTiming) {
        this.profile = profile;
        this.tracks = Map.copyOf(tracks);
        this.mediaData = List.copyOf(mediaData);
        this.movieBox = movieBox;
        this.synchronizedTiming = synchronizedTiming;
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
            var tracks = readTracks(file, movieChildren, profile, mediaData);
            var synchronizedTiming = readVideoSynchronization(file, movieChildren, tracks, profile);
            checkCancelled();
            byte[] movieBytes = new byte[Math.toIntExact(movie.length())];
            file.seek(movie.offset());
            file.readFully(movieBytes);
            checkCancelled();
            return new QuickTimeTimedMetadata(profile, tracks, mediaData, movieBytes, synchronizedTiming);
        } catch (IsoMediaBoxes.InvalidBox failure) {
            throw profile.ineligible(failure.getMessage(), failure);
        }
    }

    private static Optional<QuickTimeSynchronizedMetadata> readVideoSynchronization(RandomAccessFile file, List<Box> movie,
                                                                                    Map<Long, MetadataTrack> tracks,
                                                                                    TimedMetadataProfile profile)
            throws IOException, InterruptedException {
        if (profile != TimedMetadataProfile.PIXEL_SLOW_MOTION) {
            return Optional.empty();
        }
        var metadata = tracks.values().iterator().next().samples().synchronizedTiming().orElseThrow();
        var video = QuickTimeVideoTables.read(file, movie, QuickTimeVideoTables.Profile.PIXEL_MP4)
                .orElseThrow(() -> QuickTimeSynchronizedMetadata.unsupported("The unedited MP4 video timeline is incomplete."));
        metadata.requireVideoTiming(video);
        return Optional.of(metadata);
    }

    TimedMetadataProfile profile() {
        return profile;
    }

    Optional<QuickTimeSynchronizedMetadata> synchronizedTiming() {
        return synchronizedTiming;
    }

    Map<Long, Long> sampleCounts() {
        return tracks.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> entry.getValue().samples().count()));
    }

    Map<Long, MettSampleDescription> mettDescriptions() {
        return tracks.entrySet().stream().filter(entry -> entry.getValue().mett().isPresent())
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> entry.getValue().mett().orElseThrow()));
    }

    Map<Long, TerminalSample> terminalSamples() {
        return tracks.entrySet().stream().filter(entry -> entry.getValue().samples().terminal().isPresent())
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,
                        entry -> entry.getValue().samples().terminal().orElseThrow()));
    }

    boolean containsMediaBytes(long position, long size) {
        return QuickTimeMetadataSampleTables.containsMediaBytes(mediaData, position, size);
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
        var terminal = terminalSamples();
        for (long trackId : terminal.keySet().stream().sorted().toList()) {
            checkCancelled();
            terminal.get(trackId).addTo(zip, trackId);
        }
    }

    private static boolean qualifiedBrand(long code, TimedMetadataProfile profile) {
        return profile == TimedMetadataProfile.QUICKTIME_MEBX ? code == type("qt  ") : MP4_BRANDS.contains((int) code);
    }

    private static Map<Long, MetadataTrack> readTracks(RandomAccessFile file, List<Box> movieChildren,
                                                       TimedMetadataProfile profile, List<Box> mediaData)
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
            if (profile == TimedMetadataProfile.PIXEL_SLOW_MOTION && contains(trackChildren, type("tref"))) {
                throw invalid("The synchronized MP4 profile does not have qualified explicit track references.");
            }
            var metadata = readTimedTrack(file, trackChildren, budget, profile, mediaData);
            if (metadata.isPresent()) {
                tracks.put(trackId, metadata.orElseThrow());
            }
        }
        if (tracks.size() != profile.requiredTrackCount()) {
            throw invalid("The number of timed metadata tracks does not match the qualified profile.");
        }
        if (profile.isPixel()) {
            MettSampleDescription.requireQualifiedLayout(
                    tracks.values().stream().map(track -> track.mett().orElseThrow()).toList(), profile);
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

    private static Optional<MetadataTrack> readTimedTrack(RandomAccessFile file, List<Box> track, SampleBudget budget,
                                                          TimedMetadataProfile profile, List<Box> mediaData)
            throws IOException, InterruptedException {
        var mediaChildren = children(file, required(track, type("mdia")));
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
        var mett = readDescription(file, profile, entry, information);
        var clock = profile.isPixel()
                ? Optional.of(QuickTimeMetadataSampleTables.readClock(file, required(mediaChildren, type("mdhd"))))
                : Optional.<QuickTimeMetadataSampleTables.Clock>empty();
        checkLocalDataReference(file, information);
        var edit = readEdits(file, track, profile);
        var samples = QuickTimeMetadataSampleTables.read(file, table, budget, clock, mett, profile, mediaData,
                edit);
        return Optional.of(new MetadataTrack(samples, mett));
    }

    private static Optional<MettSampleDescription> readDescription(RandomAccessFile file, TimedMetadataProfile profile,
                                                                  Box entry, List<Box> information)
            throws IOException, InterruptedException {
        if (profile.isPixel()) {
            requireVersionZero(file, required(information, type("nmhd")));
            return Optional.of(MettSampleDescription.read(file, entry));
        }
        required(information, type("gmhd"));
        checkKeys(file, entry);
        return Optional.empty();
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

    private static Optional<Edit> readEdits(RandomAccessFile file, List<Box> track, TimedMetadataProfile profile)
            throws IOException, InterruptedException {
        if (!contains(track, EDTS)) {
            return Optional.empty();
        }
        try {
            var edits = required(children(file, required(track, EDTS)), type("elst"));
            return Optional.of(readEditList(file, edits));
        } catch (IsoMediaBoxes.InvalidBox failure) {
            if (profile == TimedMetadataProfile.PIXEL_SLOW_MOTION) {
                throw QuickTimeSynchronizedMetadata.unsupported(failure);
            }
            throw failure;
        }
    }

    private static Edit readEditList(RandomAccessFile file, Box edits) throws IOException {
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
        long leadingDuration = count == 2 ? readEdit(file, wide, true).duration() : 0;
        var media = readEdit(file, wide, false);
        return new Edit(leadingDuration, media.duration(), media.start());
    }

    private static EditSegment readEdit(RandomAccessFile file, boolean wide, boolean empty) throws IOException {
        long duration = wide ? file.readLong() : Integer.toUnsignedLong(file.readInt());
        long mediaStart = wide ? file.readLong() : file.readInt();
        int rate = file.readInt();
        boolean validStart = empty ? mediaStart == -1 : mediaStart >= 0;
        if (duration <= 0 || !validStart || rate != 0x00010000) {
            throw invalid("A QuickTime timed metadata edit has an unsupported start, duration or rate.");
        }
        return new EditSegment(duration, mediaStart);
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

    private static boolean contains(List<Box> boxes, int type) {
        return boxes.stream().anyMatch(box -> box.type() == type);
    }

    record Edit(long leadingDuration, long mediaDuration, long mediaStart) { }

    private record EditSegment(long duration, long start) { }

    private record MetadataTrack(Samples samples, Optional<MettSampleDescription> mett) { }
}
