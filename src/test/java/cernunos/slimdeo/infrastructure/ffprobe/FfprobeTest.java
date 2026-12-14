// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffprobe;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.application.inspection.VideoInspectionException;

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
                        <stream codec_type="video" codec_name="h264" width="1920" height="1080" pix_fmt="yuv420p"/>
                    </streams>
                    <format duration="5.125000"/>
                </ffprobe>
                """);

        assertEquals("h264", info.codec());
        assertEquals(1920, info.width());
        assertEquals(1080, info.height());
        assertEquals("yuv420p", info.pixelFormat());
        assertEquals(Optional.of(Duration.ofMillis(5125)), info.duration());
        assertEquals(1234, info.fileSizeBytes());
    }

    @Test
    void reportsCameraTrackTypesClockAndColorConditionWithoutSelectingTheCoverAsVideo() throws IOException {
        VideoInfo info = parse("""
                <ffprobe>
                    <streams>
                        <stream codec_type="video" codec_name="mjpeg" width="40" height="40">
                            <disposition attached_pic="1"/>
                        </stream>
                        <stream codec_type="video" codec_name="h264" width="3840" height="2160" pix_fmt="yuv420p"
                                avg_frame_rate="50/1" field_order="progressive" color_transfer="bt709">
                            <side_data_list><side_data side_data_type="Display Matrix" rotation="-90"/></side_data_list>
                        </stream>
                        <stream codec_type="audio" codec_name="pcm_s16le" channels="2" sample_rate="48000"
                                bits_per_sample="16"/>
                        <stream codec_type="data" codec_tag_string="tmcd"/>
                    </streams>
                    <chapters><chapter id="0"/></chapters>
                    <format duration="906.240000"/>
                </ffprobe>
                """);

        assertEquals("h264", info.codec());
        assertEquals(3840, info.width());
        var details = info.details().orElseThrow();
        assertEquals(Optional.of(BigDecimal.valueOf(50)), details.averageFrameRate());
        assertEquals("progressive", details.fieldOrder());
        assertEquals("bt709", details.transfer());
        assertEquals(List.of("Display Matrix"), details.videoSideData());
        assertEquals(OptionalInt.of(-90), details.displayRotation());
        assertEquals(4, details.tracks().size());
        assertEquals(OptionalInt.of(48000), details.tracks().get(2).sampleRate());
        assertEquals("tmcd", details.tracks().getLast().tag());
        assertEquals(1, details.chapterCount());
    }

    @Test
    void reportsDisplayMetadataFromTheBundledFfprobeXmlLayout() throws IOException {
        VideoInfo info = parse("""
                <ffprobe>
                    <streams>
                        <stream codec_type="video" codec_name="h264" width="1920" height="1080">
                            <side_data_list>
                                <side_data type="Display Matrix">
                                    <side_datum key="side_data_type" value="Display Matrix"/>
                                    <side_datum key="rotation" value="90"/>
                                </side_data>
                                <side_data type="Frame Cropping"/>
                            </side_data_list>
                        </stream>
                    </streams>
                </ffprobe>
                """);

        assertEquals(1920, info.width());
        assertEquals(1080, info.height());
        assertEquals(List.of("Display Matrix", "Frame Cropping"), info.details().orElseThrow().videoSideData());
        assertEquals(OptionalInt.of(90), info.details().orElseThrow().displayRotation());
    }

    @Test
    void leavesUnavailableDurationEmpty() throws IOException {
        VideoInfo info = parse("""
                <ffprobe>
                    <streams><stream codec_type="video" codec_name="av1" width="640" height="480"/></streams>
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
                    <streams><stream codec_type="video" codec_name="av1" width="0" height="480"/></streams>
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
        Path unrotated = temp.resolve("raster.mp4");
        Path video = temp.resolve("entrée vidéo 01.mp4");
        runFfmpeg("-f", "lavfi", "-i", "testsrc2=size=128x72:rate=25", "-t", "0.4", "-c:v", "mpeg4", unrotated.toString());
        runFfmpeg("-display_rotation:v:0", "90", "-i", unrotated.toString(), "-c", "copy", video.toString());
        byte[] source = Files.readAllBytes(video);

        VideoInfo info = new Ffprobe().inspect(video);

        assertEquals("mpeg4", info.codec());
        assertEquals(128, info.width());
        assertEquals(72, info.height());
        assertEquals("yuv420p", info.pixelFormat());
        assertEquals(Optional.of(Duration.ofMillis(400)), info.duration());
        assertEquals(source.length, info.fileSizeBytes());
        var details = info.details().orElseThrow();
        assertEquals(Optional.of(BigDecimal.valueOf(25)), details.averageFrameRate());
        assertEquals("video", details.tracks().getFirst().type());
        assertEquals(List.of("Display Matrix"), details.videoSideData());
        assertEquals(OptionalInt.of(90), details.displayRotation());
        assertArrayEquals(source, Files.readAllBytes(video));
    }

    private static void runFfmpeg(String... arguments) throws Exception {
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin"));
        command.addAll(List.of(arguments));
        Process ffmpeg = new ProcessBuilder(command).inheritIO().start();
        try {
            assertTrue(ffmpeg.waitFor(20, TimeUnit.SECONDS), "La génération du média a expiré");
            assertEquals(0, ffmpeg.exitValue(), "FFmpeg n’a pas généré le média de test");
        } finally {
            if (ffmpeg.isAlive()) {
                ffmpeg.destroyForcibly();
            }
        }
    }

    private static VideoInfo parse(String report) throws IOException {
        return Ffprobe.parseReport(new ByteArrayInputStream(report.getBytes(StandardCharsets.UTF_8)), 1234);
    }
}
