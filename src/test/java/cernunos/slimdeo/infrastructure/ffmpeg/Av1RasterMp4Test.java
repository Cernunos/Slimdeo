// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import cernunos.slimdeo.domain.conversion.AudioMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Av1RasterMp4Test {
    private static final QuickTimeDisplay DISPLAY = new QuickTimeDisplay(1440, 1080, 50, 50, 66, 66, -90,
            List.of(0, 65536, 0, -65536, 0, 0, 70778880, 0, 1073741824));

    @TempDir
    Path directory;

    @Test
    void updatesOnlyTheFinalMovieBoxAndKeepsTheOriginalChunkOffset() throws Exception {
        byte[] prefix = concat(box("ftyp", new byte[8]), box("mdat", new byte[]{3, 5, 7, 11}));
        int chunkOffset = prefix.length - 4;
        byte[] before = concat(prefix, movie(1440, chunkOffset));
        Path raster = Files.write(directory.resolve("raster.mp4"), before);

        Av1RasterMp4.setDisplay(raster, DISPLAY);

        byte[] after = Files.readAllBytes(raster);
        assertEquals(before.length + 40, after.length);
        assertArrayEquals(prefix, Arrays.copyOf(after, prefix.length));
        int movieSize = ByteBuffer.wrap(after).getInt(prefix.length);
        assertEquals(after.length - prefix.length, movieSize);
        assertEquals(chunkOffset, boxField(after, "stco", 8));
        assertEquals(70778880, boxField(after, "tkhd", 40 + 6 * 4));
        assertEquals(1308, boxField(after, "clap", 0));
        assertEquals(980, boxField(after, "clap", 8));
        assertEquals(0, boxField(after, "clap", 16));
        assertEquals(0, boxField(after, "clap", 24));
        assertThrows(IOException.class, () -> Av1RasterMp4.setDisplay(raster, DISPLAY));
        assertArrayEquals(after, Files.readAllBytes(raster));
    }

    @Test
    void refusesToMoveMediaDataOrPatchAnUnexpectedEncodedRaster() throws Exception {
        byte[] fileType = box("ftyp", new byte[8]);
        byte[] data = box("mdat", new byte[]{3, 5, 7, 11});
        for (byte[] bytes : List.of(concat(fileType, movie(1440, 0), data), concat(fileType, data, movie(1280, 24)))) {
            Path file = Files.write(directory.resolve("unexpected.mp4"), bytes);
            assertThrows(IOException.class, () -> Av1RasterMp4.setDisplay(file, DISPLAY));
            assertArrayEquals(bytes, Files.readAllBytes(file));
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void refusesToOpenARedirectedRasterForWriting() throws Exception {
        byte[] original = concat(box("ftyp", new byte[8]), box("mdat", new byte[]{3, 5, 7, 11}), movie(1440, 24));
        Path source = Files.write(directory.resolve("original.mp4"), original);
        Path link = Files.createSymbolicLink(directory.resolve("raster.mp4"), source);

        assertThrows(IOException.class, () -> Av1RasterMp4.setDisplay(link, DISPLAY));
        assertArrayEquals(original, Files.readAllBytes(source));
    }

    @Test
    void refusesToRewriteTheOriginalThroughAHardLink() throws Exception {
        byte[] original = concat(box("ftyp", new byte[8]), box("mdat", new byte[]{3, 5, 7, 11}), movie(1440, 24));
        Path source = Files.write(directory.resolve("original.mp4"), original);
        Path destination = directory.resolve("candidate.mkv");

        assertThrows(IOException.class, () -> FfmpegQuickTimeDisplayMux.encode(source, destination, DISPLAY,
                AudioMode.AUTO, Duration.ofSeconds(1), raster -> Files.createLink(raster, source)));

        assertArrayEquals(original, Files.readAllBytes(source));
        assertFalse(Files.exists(destination));
        try (var files = Files.list(directory)) {
            assertEquals(List.of(source), files.toList());
        }
    }

    private static byte[] movie(int width, int chunkOffset) {
        byte[] trackHeader = box("tkhd", new byte[84]);
        byte[] handler = box("hdlr", concat(new byte[8], "vide".getBytes(StandardCharsets.US_ASCII)));
        var visual = ByteBuffer.allocate(78);
        visual.putShort(24, (short) width);
        visual.putShort(26, (short) 1080);
        byte[] sample = box("av01", concat(visual.array(), box("av1C", new byte[]{0})));
        byte[] descriptionHeader = ByteBuffer.allocate(8).putInt(0).putInt(1).array();
        byte[] sampleDescription = box("stsd", concat(descriptionHeader, sample));
        byte[] chunkTable = box("stco", ByteBuffer.allocate(12).putInt(0).putInt(1).putInt(chunkOffset).array());
        byte[] sampleTable = box("stbl", concat(sampleDescription, chunkTable));
        byte[] media = box("mdia", concat(handler, box("minf", sampleTable)));
        return box("moov", box("trak", concat(trackHeader, media)));
    }

    private static int boxField(byte[] contents, String tag, int payloadOffset) {
        // All test box types are unique in these synthetic bytes.
        int tagOffset = new String(contents, StandardCharsets.ISO_8859_1).indexOf(tag);
        return ByteBuffer.wrap(contents).getInt(tagOffset + 4 + payloadOffset);
    }

    private static byte[] box(String tag, byte[] payload) {
        return ByteBuffer.allocate(8 + payload.length).putInt(8 + payload.length)
                .put(tag.getBytes(StandardCharsets.US_ASCII)).put(payload).array();
    }

    private static byte[] concat(byte[]... parts) {
        var joined = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            joined.writeBytes(part);
        }
        return joined.toByteArray();
    }
}
