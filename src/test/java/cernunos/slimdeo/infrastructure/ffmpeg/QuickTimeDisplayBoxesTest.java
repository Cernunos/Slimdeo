// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class QuickTimeDisplayBoxesTest {
    private static final QuickTimeDisplay DISPLAY = new QuickTimeDisplay(1440, 1080, 50, 50, 66, 66, -90,
            List.of(0, 65536, 0, -65536, 0, 0, 70778880, 0, 1073741824), false);
    private static final int[] INTEGER_CLAP = {1308, 1, 980, 1, 0, 1, 0, 1};

    @TempDir
    Path directory;

    @Test
    void acceptsTheExactApertureWithoutTrackApertures() throws Exception {
        QuickTimeDisplayBoxes.verify(movie(INTEGER_CLAP, new byte[0]), DISPLAY);
    }

    @Test
    void acceptsEquivalentRationalsAndCoherentTrackApertures() throws Exception {
        int[] equivalent = {2616, 2, 2940, 3, 0, 15, 0, 7};
        QuickTimeDisplayBoxes.verify(movie(equivalent, trackApertures(1308)), DISPLAY);
    }

    @Test
    void acceptsOnlyAZeroTerminatorAfterVisualSampleExtensions() throws Exception {
        QuickTimeDisplayBoxes.verify(movie(INTEGER_CLAP, trackApertures(1308), integers(0)), DISPLAY);
        assertCropRefusal(movie(INTEGER_CLAP, trackApertures(1308), integers(1)));
    }

    @Test
    void rejectsTheFractionalShiftThatCanRoundToTheSameProbeMargins() throws Exception {
        int[] quarterPixel = {1308, 1, 980, 1, 1, 4, 0, 1};
        assertCropRefusal(movie(quarterPixel, new byte[0]));
    }

    @Test
    void rejectsMissingDenominatorsAndContradictoryTrackApertures() throws Exception {
        int[] undefinedOffset = {1308, 1, 980, 1, 0, 1, 0, 0};
        assertCropRefusal(movie(undefinedOffset, new byte[0]));
        assertCropRefusal(movie(INTEGER_CLAP, trackApertures(1306)));
    }

    @Test
    void rejectsABoxThatExtendsBeyondEndOfFile() throws Exception {
        Path movie = movie(INTEGER_CLAP, new byte[0]);
        byte[] bytes = Files.readAllBytes(movie);
        Files.write(movie, Arrays.copyOf(bytes, bytes.length - 1));
        assertCropRefusal(movie);
    }

    @Test
    void reportsMp4GeometryWhenTheSourceHasACleanAperture() throws Exception {
        var rotated = new QuickTimeDisplay(1440, 1080, 0, 0, 0, 0, 90,
                List.of(0, -65536, 0, 65536, 0, 0, 0, 0, 1073741824), true);
        var source = movie(INTEGER_CLAP, new byte[0]);

        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> QuickTimeDisplayBoxes.verifyRotatedMp4(source, rotated, "avc1"));
        assertEquals(Reason.MP4_DISPLAY_MATRIX, refusal.reason());
    }

    @Test
    void checksTheRawHevcSampleEntryAndTrackMatrixForARotatedMp4() throws Exception {
        var matrix = List.of(0, 65536, 0, -65536, 0, 0, 0, 0, 1073741824);
        var rotated = new QuickTimeDisplay(1920, 1080, 0, 0, 0, 0, -90, matrix, true);
        byte[] visualDescription = box("hvc1", new byte[78]);
        byte[] table = box("stbl", box("stsd", integers(0, 1), visualDescription));
        byte[] media = box("mdia", box("hdlr", integers(0, 0, IsoMediaBoxes.type("vide"))), box("minf", table));
        byte[] identity = integers(1 << 16, 0, 0, 0, 1 << 16, 0, 0, 0, 1 << 30);
        byte[] movieHeader = box("mvhd", new byte[36], identity);
        var elements = matrix.stream().mapToInt(Integer::intValue).toArray();
        byte[] trackHeader = box("tkhd", new byte[40], integers(elements), integers(1920 << 16, 1080 << 16));
        var source = Files.write(directory.resolve("rotated.mp4"), box("moov", movieHeader, box("trak", trackHeader, media)));

        QuickTimeDisplayBoxes.verifyRotatedMp4(source, rotated, "hvc1");
        var wrongSample = assertThrows(UnsupportedSourceException.class,
                () -> QuickTimeDisplayBoxes.verifyRotatedMp4(source, rotated, "avc1"));
        assertEquals(Reason.MP4_DISPLAY_MATRIX, wrongSample.reason());

        elements[6] = 1080 << 16;
        byte[] translated = box("tkhd", new byte[40], integers(elements), integers(1920 << 16, 1080 << 16));
        Files.write(source, box("moov", movieHeader, box("trak", translated, media)));
        var wrongMatrix = assertThrows(UnsupportedSourceException.class,
                () -> QuickTimeDisplayBoxes.verifyRotatedMp4(source, rotated, "hvc1"));
        assertEquals(Reason.MP4_DISPLAY_MATRIX, wrongMatrix.reason());
    }

    private static void assertCropRefusal(Path source) {
        var refusal = assertThrows(UnsupportedSourceException.class, () -> QuickTimeDisplayBoxes.verify(source, DISPLAY));
        assertEquals(Reason.QUICKTIME_DISPLAY_CROP, refusal.reason());
    }

    private Path movie(int[] clap, byte[] apertures) throws IOException {
        return movie(clap, apertures, new byte[0]);
    }

    private Path movie(int[] clap, byte[] apertures, byte[] extensionEnding) throws IOException {
        byte[] sample = box("avc1", new byte[78], box("clap", integers(clap)), extensionEnding);
        byte[] table = box("stbl", box("stsd", integers(0, 1), sample));
        byte[] handler = box("hdlr", integers(0, 0, IsoMediaBoxes.type("vide")));
        byte[] media = box("mdia", handler, box("minf", table));
        return Files.write(directory.resolve("movie.mov"), box("moov", box("trak", apertures, media)));
    }

    private static byte[] trackApertures(int cleanWidth) {
        return box("tapt", box("clef", integers(0, cleanWidth << 16, 980 << 16)),
                box("prof", integers(0, 1440 << 16, 1080 << 16)),
                box("enof", integers(0, 1440 << 16, 1080 << 16)));
    }

    private static byte[] box(String fourcc, byte[]... content) {
        int size = 8 + Arrays.stream(content).mapToInt(bytes -> bytes.length).sum();
        var data = ByteBuffer.allocate(size);
        data.putInt(size);
        data.put(fourcc.getBytes(StandardCharsets.US_ASCII));
        for (byte[] bytes : content) {
            data.put(bytes);
        }
        return data.array();
    }

    private static byte[] integers(int... values) {
        var data = ByteBuffer.allocate(values.length * Integer.BYTES);
        for (int value : values) {
            data.putInt(value);
        }
        return data.array();
    }
}
