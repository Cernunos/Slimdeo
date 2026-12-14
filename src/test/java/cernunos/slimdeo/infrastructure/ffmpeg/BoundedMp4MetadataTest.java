// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.AnalysisBudgetExceededException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.type;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BoundedMp4MetadataTest {
    @TempDir
    Path directory;

    @Test
    void checksTheDeclaredPrefixAtTheLongVideoBoundary() throws Exception {
        var source = movie("isom", 120, video(1000), audio(100));

        assertEquals(Optional.of(Duration.ofMinutes(2)), BoundedMp4Metadata.inspect(source));
    }

    @Test
    void leavesShortMp4AndQuickTimeToTheirUsualInspection() throws Exception {
        assertEquals(Optional.empty(), BoundedMp4Metadata.inspect(movie("isom", 119, video(300_000))));
        assertEquals(Optional.empty(), BoundedMp4Metadata.inspect(movie("qt  ", 180, video(300_000))));
    }

    @Test
    void leavesHevcAndExtraTracksToTheirUsualInspectionBeforeApplyingThePrefixLimit() throws Exception {
        assertEquals(Optional.empty(), BoundedMp4Metadata.inspect(movie("isom", 180,
                sampleTrack("vide", "hvc1", 300_000))));
        assertEquals(Optional.empty(), BoundedMp4Metadata.inspect(movie("isom", 180,
                video(300_000), audio(10), audio(10))));
    }

    @Test
    void boundsTheCombinedDeclaredSampleBytesOfTheTracks() throws Exception {
        var source = movie("isom", 180, video(120_000), audio(120_000));

        assertThrows(AnalysisBudgetExceededException.class, () -> BoundedMp4Metadata.inspect(source));
    }

    @Test
    void stopsBeforeInspectingTracksInAnOversizedMovieBox() throws Exception {
        var source = movie("isom", 180, video(1000), box("free", new byte[8 * 1024 * 1024]));

        assertThrows(AnalysisBudgetExceededException.class, () -> BoundedMp4Metadata.inspect(source));
    }

    private Path movie(String brand, int seconds, byte[]... extraMovieBoxes) throws IOException {
        var format = box("ftyp", integers(type(brand), 0));
        var movie = new ByteArrayOutputStream();
        movie.write(box("mvhd", integers(0, 0, 0, 1000, seconds * 1000)));
        for (byte[] extra : extraMovieBoxes) {
            movie.write(extra);
        }
        var content = new ByteArrayOutputStream();
        content.write(format);
        content.write(box("mdat", new byte[0]));
        content.write(box("moov", movie.toByteArray()));
        return Files.write(Files.createTempFile(directory, "input-", ".mp4"), content.toByteArray());
    }

    private static byte[] video(int sampleBytes) {
        return sampleTrack("vide", "avc1", sampleBytes);
    }

    private static byte[] audio(int sampleBytes) {
        return sampleTrack("soun", "mp4a", sampleBytes);
    }

    private static byte[] sampleTrack(String handler, String description, int sampleBytes) {
        var sampleTable = new ByteArrayOutputStream();
        sampleTable.writeBytes(box("stsd", integers(0, 1, 8, type(description))));
        sampleTable.writeBytes(box("stsz", integers(0, sampleBytes, 3500)));
        var media = new ByteArrayOutputStream();
        media.writeBytes(box("hdlr", integers(0, 0, type(handler))));
        media.writeBytes(box("minf", box("stbl", sampleTable.toByteArray())));
        return box("trak", box("mdia", media.toByteArray()));
    }

    private static byte[] integers(int... values) {
        var bytes = ByteBuffer.allocate(values.length * Integer.BYTES);
        for (int value : values) {
            bytes.putInt(value);
        }
        return bytes.array();
    }

    private static byte[] box(String name, byte[] payload) {
        return ByteBuffer.allocate(8 + payload.length).putInt(8 + payload.length).putInt(type(name)).put(payload).array();
    }
}
