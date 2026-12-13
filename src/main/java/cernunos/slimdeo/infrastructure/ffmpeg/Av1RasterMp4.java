// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.Box;

import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.type;

/** Sets a display matrix and clean aperture on the video-only MP4 produced by the raster encoder. */
final class Av1RasterMp4 {
    private static final int CLEAN_APERTURE_BYTES = 40;
    private static final int VISUAL_SAMPLE_ENTRY_BYTES = 78;
    private static final int MAX_MOVIE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_BOXES = 64;

    private Av1RasterMp4() {
    }

    static void setDisplay(Path raster, QuickTimeDisplay display) throws IOException, InterruptedException {
        checkInterrupted();
        try (var channel = FileChannel.open(raster, StandardOpenOption.READ, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS)) {
            var file = new RasterFile(channel);
            Layout layout = readLayout(file, display);
            checkInterrupted();
            file.channel().position(layout.matrixOffset());
            for (int value : display.matrix()) {
                file.output().writeInt(value);
            }
            insertAperture(file, layout, display);
        }
        checkInterrupted();
    }

    private static Layout readLayout(RasterFile file, QuickTimeDisplay display) throws IOException, InterruptedException {
        Box movie = terminalMovie(file);
        var movieChildren = children(file, movie);
        if (movieChildren.stream().anyMatch(box -> box.type() == type("mvex"))) {
            throw malformed("A fragmented raster MP4 cannot be used for the display remux.");
        }
        Box track = requireUnique(movieChildren, "trak");
        var trackChildren = children(file, track);
        Box trackHeader = requireUnique(trackChildren, "tkhd");
        Box media = requireUnique(trackChildren, "mdia");
        var mediaChildren = children(file, media);
        requireVideoHandler(file, requireUnique(mediaChildren, "hdlr"));
        Box mediaInfo = requireUnique(mediaChildren, "minf");
        Box sampleTable = requireUnique(children(file, mediaInfo), "stbl");
        Box sampleDescription = requireUnique(children(file, sampleTable), "stsd");
        Box sampleEntry = rasterEntry(file, sampleDescription, display);
        var sizesToGrow = List.of(movie, track, media, mediaInfo, sampleTable, sampleDescription, sampleEntry);
        requireExplicitSizes(file, sizesToGrow);
        return new Layout(movie.end(), matrixOffset(file, trackHeader), sampleEntry.end(), sizesToGrow);
    }

    private static Box terminalMovie(RasterFile file) throws IOException, InterruptedException {
        long length = file.channel().size();
        var topLevel = boxes(file, 0, length);
        Box fileType = requireUnique(topLevel, "ftyp");
        Box mediaData = requireUnique(topLevel, "mdat");
        Box movie = requireUnique(topLevel, "moov");
        if (fileType.offset() != 0 || mediaData.payloadLength() == 0 || mediaData.offset() >= movie.offset()
                || movie.end() != length || movie.length() > MAX_MOVIE_BYTES - CLEAN_APERTURE_BYTES
                || topLevel.stream().anyMatch(box -> box.type() == type("moof"))) {
            throw malformed("The raster MP4 must contain one media block followed by a bounded final movie box.");
        }
        return movie;
    }

    private static void requireVideoHandler(RasterFile file, Box handler) throws IOException {
        if (handler.payloadLength() < 12) {
            throw malformed("The raster MP4 has no valid video handler.");
        }
        if (file.inputAt(handler.payload() + 8).readInt() != type("vide")) {
            throw malformed("The raster MP4 does not contain a video track.");
        }
    }

    private static Box rasterEntry(RasterFile file, Box description, QuickTimeDisplay display)
            throws IOException, InterruptedException {
        if (description.payloadLength() < 8) {
            throw malformed("The raster MP4 has no visual sample description.");
        }
        var descriptionInput = file.inputAt(description.payload());
        if (descriptionInput.readInt() != 0 || descriptionInput.readInt() != 1) {
            throw malformed("The raster MP4 must have one visual sample description.");
        }
        Box entry = file.headerAt(description.payload() + 8, description.end());
        if (entry.type() != type("av01") || entry.end() != description.end()
                || entry.payloadLength() < VISUAL_SAMPLE_ENTRY_BYTES) {
            throw malformed("The raster MP4 must have one AV1 visual sample entry.");
        }
        var entryInput = file.inputAt(entry.payload() + 24);
        if (entryInput.readUnsignedShort() != display.rasterWidth() || entryInput.readUnsignedShort() != display.rasterHeight()) {
            throw malformed("The intermediate raster size changed during encoding.");
        }
        requireUncropped(file, entry);
        return entry;
    }

    private static void requireUncropped(RasterFile file, Box entry) throws IOException, InterruptedException {
        var extensions = boxes(file, entry.payload() + VISUAL_SAMPLE_ENTRY_BYTES, entry.end());
        if (extensions.stream().anyMatch(box -> box.type() == type("clap"))) {
            throw malformed("The encoded raster already contains a clean aperture.");
        }
        requireUnique(extensions, "av1C");
    }

    private static long matrixOffset(RasterFile file, Box trackHeader) throws IOException {
        if (trackHeader.payloadLength() == 0) {
            throw malformed("The raster MP4 has an empty track header.");
        }
        int offset = switch (file.inputAt(trackHeader.payload()).readUnsignedByte()) {
            case 0 -> 40;
            case 1 -> 52;
            default -> throw malformed("The raster MP4 has an unsupported track header version.");
        };
        if (trackHeader.payloadLength() != offset + 44) {
            throw malformed("The raster MP4 has an unexpected track header length.");
        }
        return trackHeader.payload() + offset;
    }

    private static void requireExplicitSizes(RasterFile file, List<Box> boxes) throws IOException {
        for (Box box : boxes) {
            if (file.inputAt(box.offset()).readInt() != box.length()) {
                throw malformed("The raster MP4 contains a movie box without a bounded 32-bit size.");
            }
        }
    }

    private static void insertAperture(RasterFile file, Layout layout, QuickTimeDisplay display)
            throws IOException, InterruptedException {
        // Only the suffix of moov moves. Every media chunk remains at its original file offset.
        byte[] suffix = new byte[Math.toIntExact(layout.end() - layout.insertion())];
        file.inputAt(layout.insertion()).readFully(suffix);
        checkInterrupted();
        file.channel().position(layout.insertion());
        writeAperture(file.output(), display);
        file.output().write(suffix);
        for (Box box : layout.sizesToGrow()) {
            file.channel().position(box.offset());
            file.output().writeInt(Math.toIntExact(box.length()) + CLEAN_APERTURE_BYTES);
        }
    }

    private static void writeAperture(DataOutputStream file, QuickTimeDisplay display) throws IOException {
        file.writeInt(CLEAN_APERTURE_BYTES);
        file.writeInt(type("clap"));
        file.writeInt(display.rasterWidth() - display.cropLeft() - display.cropRight());
        file.writeInt(1);
        file.writeInt(display.rasterHeight() - display.cropTop() - display.cropBottom());
        file.writeInt(1);
        file.writeInt(display.cropLeft() - display.cropRight());
        file.writeInt(2);
        file.writeInt(display.cropTop() - display.cropBottom());
        file.writeInt(2);
    }

    private static List<Box> children(RasterFile file, Box parent) throws IOException, InterruptedException {
        return boxes(file, parent.payload(), parent.end());
    }

    private static List<Box> boxes(RasterFile file, long start, long end) throws IOException, InterruptedException {
        var result = new ArrayList<Box>();
        for (long offset = start; offset < end; ) {
            checkInterrupted();
            if (result.size() >= MAX_BOXES) {
                throw malformed("The raster MP4 has too many boxes in one container.");
            }
            Box box = file.headerAt(offset, end);
            result.add(box);
            offset = box.end();
        }
        return result;
    }

    private static Box requireUnique(List<Box> boxes, String tag) throws IOException {
        var found = boxes.stream().filter(box -> box.type() == type(tag)).toList();
        if (found.size() != 1) {
            throw malformed("The raster MP4 must have exactly one " + tag + " box here.");
        }
        return found.getFirst();
    }

    private static IOException malformed(String detail) {
        return new IOException(detail);
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("QuickTime presentation mux cancelled");
        }
    }

    private record Layout(long end, long matrixOffset, long insertion, List<Box> sizesToGrow) { }

    private record RasterFile(FileChannel channel, DataInputStream input, DataOutputStream output) {
        RasterFile(FileChannel channel) {
            this(channel, new DataInputStream(Channels.newInputStream(channel)),
                    new DataOutputStream(Channels.newOutputStream(channel)));
        }

        DataInputStream inputAt(long position) throws IOException {
            channel.position(position);
            return input;
        }

        Box headerAt(long position, long end) throws IOException {
            return IsoMediaBoxes.readHeader(inputAt(position), position, end);
        }
    }
}
