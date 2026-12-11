// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import io.github.cernunos.slimdeo.application.PassagePreview.Position;
import io.github.cernunos.slimdeo.application.PassageReport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class PassagePreviewIntegrationTest {
    @TempDir
    Path directory;

    @Test
    void showsTheSameDecodedFrameWithDifferentAudioLeadIns() throws Exception {
        Path source = directory.resolve("entrée sdr.mkv");
        Path output = directory.resolve("sortie av1.mkv");
        createSource(source);
        createCandidate(source, output);
        assertEquals(List.of("1.400000", "0.000000"), videoAndContainerStarts(output));
        byte[] sourceVideo = Files.readAllBytes(source);
        byte[] outputVideo = Files.readAllBytes(output);
        var report = new PassageReport(BigDecimal.valueOf(92), BigDecimal.valueOf(94),
                Duration.ofMillis(200), Duration.ofSeconds(1), 1, 5);
        var preview = new FfmpegPassagePreview();
        var positions = List.of(
                new ExpectedFrame(Position.START, 200, 16),
                new ExpectedFrame(Position.MIDDLE, 600, 8),
                new ExpectedFrame(Position.END, 1000, 0));

        for (ExpectedFrame frame : positions) {
            var comparison = preview.compare(source, output, report, frame.position());

            assertEquals(Duration.ofMillis(frame.milliseconds()), comparison.offset());
            assertFrameImage(comparison.sourcePng(), frame.colorChannelShift());
            assertFrameImage(comparison.outputPng(), frame.colorChannelShift());
        }
        assertArrayEquals(sourceVideo, Files.readAllBytes(source));
        assertArrayEquals(outputVideo, Files.readAllBytes(output));
        try (var files = Files.list(directory)) {
            assertEquals(2, files.count());
        }
    }

    @Test
    void rejectsASelfComparisonOrAnUnavailableFrame() throws Exception {
        Path source = directory.resolve("entrée.mkv");
        Path output = directory.resolve("sortie.mkv");
        createSource(source);
        Files.copy(source, output);
        var report = new PassageReport(BigDecimal.valueOf(92), BigDecimal.valueOf(94),
                Duration.ofSeconds(2), Duration.ofMillis(200), 10, 1);
        var preview = new FfmpegPassagePreview();

        assertThrows(IOException.class, () -> preview.compare(source, source, report, Position.MIDDLE));
        assertThrows(IOException.class, () -> preview.compare(source, output, report, Position.MIDDLE));
    }

    private void createSource(Path source) throws Exception {
        String filter = "color=red:s=800x600:r=5:d=0.4[a];"
                + "color=green:s=800x600:r=5:d=0.4[b];"
                + "color=blue:s=800x600:r=5:d=0.4[c];[a][b][c]concat=n=3:v=1:a=0,setsar=2/1";
        MediaCommands.run(directory, List.of("ffmpeg", "-nostdin", "-v", "error", "-f", "lavfi", "-i", filter,
                "-c:v", "ffv1", "-threads", "1", source.toString()), Duration.ofSeconds(30));
    }

    private void createCandidate(Path source, Path output) throws Exception {
        MediaCommands.run(directory, List.of("ffmpeg", "-nostdin", "-v", "error",
                "-itsoffset", "1.4", "-i", source.toString(), "-f", "lavfi", "-i", "sine=r=48000:d=3",
                "-map", "0:V:0", "-map", "1:a:0", "-c:v", "libsvtav1", "-preset", "8", "-crf", "24",
                "-svtav1-params", "lp=4", "-c:a", "pcm_s16le", output.toString()), Duration.ofSeconds(45));
    }

    private List<String> videoAndContainerStarts(Path output) throws Exception {
        return MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-select_streams", "v:0",
                        "-show_entries", "stream=start_time:format=start_time", "-of", "csv=p=0",
                        output.toString()), Duration.ofSeconds(15)).lines().toList();
    }

    private static void assertFrameImage(byte[] png, int shift) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        assertNotNull(image);
        assertEquals(640, image.getWidth());
        assertEquals(240, image.getHeight());
        int rgb = image.getRGB(image.getWidth() / 2, image.getHeight() / 2);
        for (int channel : List.of(0, 8, 16)) {
            int component = (rgb >> channel) & 255;
            assertTrue(channel == shift ? component > 100 : component < 25,
                    () -> "Unexpected colour at channel shift " + channel + ": " + component);
        }
    }

    private record ExpectedFrame(Position position, long milliseconds, int colorChannelShift) {
    }
}
