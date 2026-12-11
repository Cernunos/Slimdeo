// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class FfmpegLutIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofMinutes(1);

    @TempDir
    Path directory;

    @ParameterizedTest
    @CsvSource({"tv,64,940", "pc,0,1023"})
    void rendersTheSelectedLutWithExplicitLevelsAndPreservesTheInputs(String range, int black, int white) throws Exception {
        Path original = directory.resolve("original.mkv");
        String picture = "nullsrc=s=320x180:r=50,format=yuv422p10le,geq=lum='if(lt(X,W/2)," + black + ","
                + white + ")':cb=512:cr=512";
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-n", "-f", "lavfi", "-i", picture,
                "-frames:v", "3", "-c:v", "ffv1", "-pix_fmt", "yuv422p10le", "-colorspace", "bt709",
                "-color_range", range, "-chroma_sample_location", "left", original.toString()), TIMEOUT);
        byte[] before = Files.readAllBytes(original);
        byte[] selected = FfmpegLutTest.INVERT_RGB.getBytes(StandardCharsets.UTF_8);
        Path selection = Files.write(directory.resolve("Choix d'été #1.cube"), selected);
        var lut = FfmpegLut.prepare(FfmpegLutTest.approved(selection, selected), directory).orElseThrow();
        var format = FfmpegPictureFormat.read(original, directory);
        assertEquals(range, format.range());
        Path reference = directory.resolve("reference.mkv");
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-n", "-noauto_conversion_filters", "-i",
                original.toString(), "-vf", lut.filter(format), "-c:v", "ffv1", "-pix_fmt", "+yuv422p10le",
                "-color_range", "tv", "-chroma_sample_location", "left"));
        lut.addOutputOptions(command);
        command.add(reference.toString());
        MediaCommands.run(lut.directory(), command, TIMEOUT);

        var rendered = FfmpegPictureFormat.read(reference, directory);
        assertEquals("yuv422p10le", rendered.pixels());
        assertEquals("tv", rendered.range());
        assertEquals("left", rendered.chromaLocation());
        var luma = ByteBuffer.wrap(MediaCommands.runBytes(directory, List.of("ffmpeg", "-v", "error", "-i",
                reference.toString(), "-frames:v", "1", "-pix_fmt", "+yuv422p10le", "-f", "rawvideo", "-"),
                TIMEOUT)).order(ByteOrder.LITTLE_ENDIAN);
        // swscale's matrix coefficients round near the legal luma endpoints in 10 bits.
        assertEquals(940, luma.getShort(0), 4.0);
        assertEquals(64, luma.getShort(318 * Short.BYTES), 4.0);
        var score = VmafScorer.measureFullVideo(original, reference, directory, TIMEOUT, Duration.ofMillis(20),
                format, 3, frames -> { }, Optional.of(lut));
        assertEquals(3L, score.frameCount());
        var exact = VmafScorer.measureExcerpts(reference, reference, directory, TIMEOUT, rendered);
        assertEquals(exact.measurement().score(), score.measurement().score());
        assertArrayEquals(before, Files.readAllBytes(original));
        assertArrayEquals(selected, Files.readAllBytes(selection));
    }
}
