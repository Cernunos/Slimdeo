// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffprobe;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import io.github.cernunos.slimdeo.application.VideoInfo;
import io.github.cernunos.slimdeo.application.VideoInspectionException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FfprobeTest {
    @Test
    void reportsVideoCharacteristics() throws IOException {
        VideoInfo info = parse("""
                <ffprobe>
                    <streams>
                        <stream codec_name="h264" width="1920" height="1080" pix_fmt="yuv420p"/>
                    </streams>
                    <format duration="5.125000"/>
                </ffprobe>
                """);

        assertEquals(new VideoInfo("h264", 1920, 1080, "yuv420p",
                Optional.of(Duration.ofMillis(5125)), 1234), info);
    }

    @Test
    void leavesUnavailableDurationEmpty() throws IOException {
        VideoInfo info = parse("""
                <ffprobe>
                    <streams><stream codec_name="av1" width="640" height="480"/></streams>
                    <format duration="N/A"/>
                </ffprobe>
                """);

        assertTrue(info.duration().isEmpty());
    }

    @Test
    void reportsMissingVideoTrack() {
        var error = assertThrows(VideoInspectionException.class, () -> parse("<ffprobe><streams/></ffprobe>"));

        assertEquals(VideoInspectionException.Reason.NO_VIDEO_STREAM, error.reason());
    }

    @Test
    void rejectsAnIncompleteReport() {
        assertThrows(IOException.class, () -> parse("<ffprobe><streams>"));
    }

    @Test
    void rejectsABadFrameSize() {
        assertThrows(IOException.class, () -> parse("""
                <ffprobe>
                    <streams><stream codec_name="av1" width="0" height="480"/></streams>
                </ffprobe>
                """));
    }

    @Test
    void rejectsADoctypeDeclaration() {
        assertThrows(IOException.class, () -> parse("""
                <!DOCTYPE ffprobe>
                <ffprobe>
                    <streams><stream codec_name="av1" width="640" height="480"/></streams>
                </ffprobe>
                """));
    }

    @Test
    void rejectsMissingInputBeforeLaunchingFfprobe(@TempDir Path temp) {
        Path missing = temp.resolve("absente.mp4");

        assertThrows(IOException.class, () -> new Ffprobe().inspect(missing));
        assertFalse(Files.exists(missing));
    }

    @Test
    @EnabledIfSystemProperty(named = "media.integration", matches = "true")
    void inspectsARealVideoWithoutChangingIt(@TempDir Path temp) throws Exception {
        Path video = temp.resolve("entrée vidéo 01.mp4");
        Process ffmpeg = new ProcessBuilder("ffmpeg", "-v", "error", "-nostdin", "-f", "lavfi", "-i",
                "testsrc2=size=128x72:rate=25", "-t", "0.4", "-c:v", "mpeg4", video.toString())
                .inheritIO()
                .start();
        try {
            assertTrue(ffmpeg.waitFor(20, TimeUnit.SECONDS), "La génération du média a expiré");
            assertEquals(0, ffmpeg.exitValue(), "FFmpeg n’a pas généré le média de test");
        } finally {
            if (ffmpeg.isAlive()) {
                ffmpeg.destroyForcibly();
            }
        }
        byte[] source = Files.readAllBytes(video);

        VideoInfo info = new Ffprobe().inspect(video);

        assertEquals(new VideoInfo("mpeg4", 128, 72, "yuv420p",
                Optional.of(Duration.ofMillis(400)), source.length), info);
        assertArrayEquals(source, Files.readAllBytes(video));
    }

    private static VideoInfo parse(String report) throws IOException {
        return Ffprobe.parseReport(new ByteArrayInputStream(report.getBytes(StandardCharsets.UTF_8)), 1234);
    }
}
