// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.Box;

import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.type;

/** Checks original display boxes independently of decoder geometry and color. */
final class QuickTimeDisplayBoxes {
    private static final int MAX_BOXES = 4096;
    private static final int VISUAL_SAMPLE_FIELDS = 78;
    private static final int MAX_HEVC_CONFIGURATION_BYTES = 64 * 1024;
    private static final Mp4ColorSignal FULL_RANGE_BT709 = new Mp4ColorSignal(1, 1, 1, true);
    private static final List<Integer> IDENTITY_MATRIX = List.of(1 << 16, 0, 0, 0, 1 << 16, 0, 0, 0, 1 << 30);

    private QuickTimeDisplayBoxes() { }

    static void verify(Path source, QuickTimeDisplay display) throws IOException, InterruptedException {
        try (var file = new RandomAccessFile(source.toFile(), "r")) {
            var movie = required(boxes(file, 0, file.length()), "moov");
            var video = videoTrack(file, movie);
            var sample = visualSample(file, video, "avc1");
            verifyCleanAperture(file, sample, display);
            verifyTrackApertures(file, video, display);
        } catch (IsoMediaBoxes.InvalidBox | EOFException failure) {
            var invalid = invalid("The QuickTime aperture box is truncated or invalid.");
            invalid.initCause(failure);
            throw invalid;
        }
    }

    static void verifyRotatedMp4(Path source, QuickTimeDisplay display, String sampleEntry) throws IOException, InterruptedException {
        verifyRotatedMp4(source, display, sampleEntry, false);
    }

    static void verifyRotatedMp4(Path source, QuickTimeDisplay display, String sampleEntry, boolean requireBt709Color)
            throws IOException, InterruptedException {
        verifyMp4(source, display.matrix(), display.rasterWidth(), display.rasterHeight(), sampleEntry, requireBt709Color);
    }

    static void verifyLandscapeMp4(Path source, int width, int height, String sampleEntry)
            throws IOException, InterruptedException {
        verifyMp4(source, IDENTITY_MATRIX, width, height, sampleEntry, false);
    }

    private static void verifyMp4(Path source, List<Integer> matrix, int width, int height, String sampleEntry,
                                  boolean requireBt709Color) throws IOException, InterruptedException {
        boolean matchesColor;
        try (var file = new RandomAccessFile(source.toFile(), "r")) {
            var movie = required(boxes(file, 0, file.length()), "moov");
            var video = videoTrack(file, movie);
            var sample = visualSample(file, video, sampleEntry);
            if (sample.payloadLength() < VISUAL_SAMPLE_FIELDS) {
                throw invalid("The MP4 video sample description is truncated.");
            }
            var extensions = boxes(file, sample.payload() + VISUAL_SAMPLE_FIELDS, sample.end());
            if (!ofType(video, "tapt").isEmpty() || !ofType(extensions, "clap").isEmpty()) {
                throw invalid("The MP4 requires an uncropped video sample description and track.");
            }
            verifyTrackMatrix(file, required(video, "tkhd"), matrix, width, height);
            verifyMovieMatrix(file, required(children(file, movie), "mvhd"));
            matchesColor = !requireBt709Color || readNclx(file, extensions).filter(FULL_RANGE_BT709::equals).isPresent();
        } catch (UnsupportedSourceException | IsoMediaBoxes.InvalidBox | EOFException failure) {
            var refusal = new UnsupportedSourceException(Reason.MP4_DISPLAY_MATRIX, failure.getMessage());
            refusal.initCause(failure);
            throw refusal;
        }
        if (!matchesColor) {
            throw new UnsupportedSourceException(Reason.MP4_COLOR_DECLARATION,
                    "The MP4 sample description must declare full-range BT.709 independently of the decoded pictures.");
        }
    }

    static Optional<Mp4ColorSignal> readMp4Color(Path source, String sampleEntry) throws IOException, InterruptedException {
        try (var file = new RandomAccessFile(source.toFile(), "r")) {
            return readNclx(file, visualExtensions(file, sampleEntry));
        } catch (UnsupportedSourceException | IsoMediaBoxes.InvalidBox | EOFException invalid) {
            return Optional.empty();
        }
    }

    static Optional<byte[]> readHevcConfiguration(Path source, String sampleEntry) throws IOException, InterruptedException {
        try (var file = new RandomAccessFile(source.toFile(), "r")) {
            var matches = ofType(visualExtensions(file, sampleEntry), "hvcC");
            if (matches.size() != 1 || matches.getFirst().payloadLength() > MAX_HEVC_CONFIGURATION_BYTES) {
                return Optional.empty();
            }
            var configuration = matches.getFirst();
            byte[] data = new byte[(int) configuration.payloadLength()];
            file.seek(configuration.payload());
            file.readFully(data);
            return Optional.of(data);
        } catch (UnsupportedSourceException | IsoMediaBoxes.InvalidBox | EOFException invalid) {
            return Optional.empty();
        }
    }

    private static List<Box> visualExtensions(RandomAccessFile file, String sampleEntry) throws IOException, InterruptedException {
        var movie = required(boxes(file, 0, file.length()), "moov");
        var sample = visualSample(file, videoTrack(file, movie), sampleEntry);
        return sample.payloadLength() < VISUAL_SAMPLE_FIELDS ? List.of()
                : boxes(file, sample.payload() + VISUAL_SAMPLE_FIELDS, sample.end());
    }

    private static Optional<Mp4ColorSignal> readNclx(RandomAccessFile file, List<Box> extensions) throws IOException {
        var boxes = ofType(extensions, "colr");
        if (boxes.size() != 1 || boxes.getFirst().payloadLength() != 11) {
            return Optional.empty();
        }
        file.seek(boxes.getFirst().payload());
        if (file.readInt() != type("nclx")) {
            return Optional.empty();
        }
        int primaries = file.readUnsignedShort();
        int transfer = file.readUnsignedShort();
        int matrix = file.readUnsignedShort();
        return switch (file.readUnsignedByte()) {
            case 0 -> Optional.of(new Mp4ColorSignal(primaries, transfer, matrix, false));
            case 128 -> Optional.of(new Mp4ColorSignal(primaries, transfer, matrix, true));
            default -> Optional.empty();
        };
    }

    private static void verifyTrackMatrix(RandomAccessFile file, Box header, List<Integer> matrix, int width, int height)
            throws IOException {
        int matrixOffset = matrixOffset(file, header, 40, 52);
        for (int index = 0; index < matrix.size(); index++) {
            if (readInt(file, header, matrixOffset + index * 4) != matrix.get(index)) {
                throw invalid("The MP4 track matrix differs from the qualified presentation.");
            }
        }
        if (readInt(file, header, matrixOffset + 36) != width << 16 || readInt(file, header, matrixOffset + 40) != height << 16) {
            throw invalid("The MP4 track dimensions disagree with the decoded raster.");
        }
    }

    private static void verifyMovieMatrix(RandomAccessFile file, Box header) throws IOException {
        int matrixOffset = matrixOffset(file, header, 36, 48);
        for (int index = 0; index < IDENTITY_MATRIX.size(); index++) {
            if (readInt(file, header, matrixOffset + index * 4) != IDENTITY_MATRIX.get(index)) {
                throw invalid("The MP4 requires an identity movie matrix.");
            }
        }
    }

    private static int matrixOffset(RandomAccessFile file, Box header, int versionZero, int versionOne) throws IOException {
        return switch (readInt(file, header, 0) >>> 24) {
            case 0 -> versionZero;
            case 1 -> versionOne;
            default -> throw invalid("The rotated MP4 header uses an unsupported matrix layout.");
        };
    }

    private static List<Box> videoTrack(RandomAccessFile file, Box movie) throws IOException, InterruptedException {
        List<Box> video = List.of();
        for (var track : ofType(children(file, movie), "trak")) {
            var trackBoxes = children(file, track);
            var media = children(file, required(trackBoxes, "mdia"));
            var handler = required(media, "hdlr");
            if (readInt(file, handler, 8) == type("vide")) {
                if (!video.isEmpty()) {
                    throw invalid("The QuickTime aperture requires exactly one video track.");
                }
                video = trackBoxes;
            }
        }
        if (video.isEmpty()) {
            throw invalid("The QuickTime aperture has no corresponding video track.");
        }
        return video;
    }

    private static Box visualSample(RandomAccessFile file, List<Box> video, String sampleEntry) throws IOException, InterruptedException {
        var media = children(file, required(video, "mdia"));
        var information = children(file, required(media, "minf"));
        var table = children(file, required(information, "stbl"));
        var description = required(table, "stsd");
        if (readInt(file, description, 0) != 0 || readInt(file, description, 4) != 1) {
            throw invalid("The QuickTime aperture requires exactly one video sample description.");
        }
        var samples = boxes(file, description.payload() + 8, description.end());
        if (samples.size() != 1) {
            throw invalid("The QuickTime aperture video sample description is incomplete.");
        }
        return required(samples, sampleEntry);
    }

    private static void verifyCleanAperture(RandomAccessFile file, Box sample, QuickTimeDisplay display)
            throws IOException, InterruptedException {
        if (sample.payloadLength() < VISUAL_SAMPLE_FIELDS) {
            throw invalid("The QuickTime video sample description is truncated.");
        }
        var clap = required(boxes(file, sample.payload() + VISUAL_SAMPLE_FIELDS, sample.end(), true), "clap");
        if (clap.payloadLength() != 8L * Integer.BYTES) {
            throw invalid("The QuickTime clean aperture description has an unsupported structure.");
        }
        file.seek(clap.payload());
        verifyRationals(file, display.cleanWidth(), display.cleanHeight(), 0, 0);
    }

    private static void verifyTrackApertures(RandomAccessFile file, List<Box> video, QuickTimeDisplay display)
            throws IOException, InterruptedException {
        var descriptions = ofType(video, "tapt");
        if (descriptions.isEmpty()) {
            return;
        }
        if (descriptions.size() != 1) {
            throw invalid("The QuickTime track has more than one aperture description.");
        }
        var apertures = children(file, descriptions.getFirst());
        if (apertures.size() != 3) {
            throw invalid("The QuickTime track aperture description is incomplete or unsupported.");
        }
        verifyIntegers(file, required(apertures, "clef"), 0, display.cleanWidth() << 16, display.cleanHeight() << 16);
        verifyIntegers(file, required(apertures, "prof"), 0, display.rasterWidth() << 16, display.rasterHeight() << 16);
        verifyIntegers(file, required(apertures, "enof"), 0, display.rasterWidth() << 16, display.rasterHeight() << 16);
    }

    private static void verifyIntegers(RandomAccessFile file, Box box, int... values) throws IOException {
        if (box.payloadLength() != (long) values.length * Integer.BYTES) {
            throw invalid("The QuickTime aperture description has an unsupported structure.");
        }
        file.seek(box.payload());
        for (int value : values) {
            if (file.readInt() != value) {
                throw invalid("The QuickTime aperture contains fractional or unsupported dimensions or offsets.");
            }
        }
    }

    private static void verifyRationals(RandomAccessFile file, int... values) throws IOException {
        for (int value : values) {
            int numerator = file.readInt();
            int denominator = file.readInt();
            if (denominator <= 0 || numerator != (long) value * denominator) {
                throw invalid("The QuickTime clean aperture has fractional or unsupported dimensions or offsets.");
            }
        }
    }

    private static int readInt(RandomAccessFile file, Box box, int position) throws IOException {
        if (box.payloadLength() < position + Integer.BYTES) {
            throw invalid("The QuickTime aperture description is truncated.");
        }
        file.seek(box.payload() + position);
        return file.readInt();
    }

    private static List<Box> children(RandomAccessFile file, Box container) throws IOException, InterruptedException {
        return boxes(file, container.payload(), container.end());
    }

    private static List<Box> boxes(RandomAccessFile file, long start, long end) throws IOException, InterruptedException {
        return boxes(file, start, end, false);
    }

    private static List<Box> boxes(RandomAccessFile file, long start, long end, boolean visualExtensions)
            throws IOException, InterruptedException {
        var result = new ArrayList<Box>();
        for (long offset = start; offset < end; ) {
            if (Thread.interrupted()) {
                throw new InterruptedException("QuickTime aperture inspection interrupted");
            }
            if (visualExtensions && end - offset == Integer.BYTES) {
                // Legacy QuickTime visual sample descriptions may end with a four-byte zero terminator.
                file.seek(offset);
                if (file.readInt() == 0) {
                    break;
                }
            }
            if (result.size() == MAX_BOXES) {
                throw invalid("The QuickTime aperture has too many enclosing metadata boxes.");
            }
            var box = IsoMediaBoxes.header(file, offset, end);
            result.add(box);
            offset = box.end();
        }
        return result;
    }

    private static Box required(List<Box> boxes, String fourcc) throws UnsupportedSourceException {
        var matches = ofType(boxes, fourcc);
        if (matches.size() != 1) {
            throw invalid("The QuickTime aperture requires exactly one " + fourcc + " box.");
        }
        return matches.getFirst();
    }

    private static List<Box> ofType(List<Box> boxes, String fourcc) {
        int expected = type(fourcc);
        return boxes.stream().filter(box -> box.type() == expected).toList();
    }

    private static UnsupportedSourceException invalid(String explanation) {
        return new UnsupportedSourceException(Reason.QUICKTIME_DISPLAY_CROP, explanation);
    }
}
