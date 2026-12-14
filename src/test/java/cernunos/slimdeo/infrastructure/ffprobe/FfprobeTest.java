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
import java.util.OptionalLong;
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
                        <stream codec_type="video" codec_name="h264" width="1920" height="1080" pix_fmt="yuv420p"
                                r_frame_rate="30000/1001" time_base="1/90000" start_pts="-23" duration_ts="186728" nb_frames="62"/>
                    </streams>
                    <format duration="5.125000" format_name="mov,mp4,m4a,3gp,3g2,mj2"/>
                </ffprobe>
                """);

        assertEquals("h264", info.codec());
        assertEquals(1920, info.width());
        assertEquals(1080, info.height());
        assertEquals("yuv420p", info.pixelFormat());
        assertEquals(Optional.of(Duration.ofMillis(5125)), info.duration());
        assertEquals(1234, info.fileSizeBytes());
        assertEquals("mov,mp4,m4a,3gp,3g2,mj2", info.container());
        var timing = info.details().orElseThrow().tracks().getFirst().timing();
        assertEquals(Optional.of(new VideoInfo.TimeBase(1, 90000)), timing.timeBase());
        assertTrue(timing.nominalFrameRate().orElseThrow().compareTo(new BigDecimal("29.97")) > 0);
        assertEquals(OptionalLong.of(-23), timing.startPts());
        assertEquals(OptionalLong.of(186728), timing.durationTs());
        assertEquals(OptionalLong.of(62), timing.frameCount());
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
        assertEquals(List.of("Display Matrix"), details.display().types());
        assertEquals(OptionalInt.of(-90), details.display().rotation());
        assertTrue(details.display().matrix().isEmpty());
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
                        <stream index="0" codec_type="video" codec_name="h264" codec_tag_string="avc1" profile="High"
                                width="1920" height="1080" sample_aspect_ratio="1:1" pix_fmt="yuv420p">
                            <side_data_list>
                                <side_data type="Display Matrix">
                                    <side_datum key="side_data_type" value="Display Matrix"/>
                                    <side_datum key="displaymatrix" value="
                                    00000000: 0 65536 0
                                    00000001: -65536 0 0
                                    00000002: 0 0 1073741824
                                    "/>
                                    <side_datum key="rotation" value="-90"/>
                                </side_data>
                                <side_data type="Frame Cropping"/>
                            </side_data_list>
                        </stream>
                        <stream index="1" codec_type="audio" codec_name="aac" codec_tag_string="mp4a" profile="LC"
                                sample_rate="48000" channels="2" channel_layout="stereo"/>
                        <stream index="2" codec_type="video" codec_name="mpeg4" width="720" height="576"
                                sample_aspect_ratio="16:15" pix_fmt="yuv420p" color_range="tv"/>
                    </streams>
                </ffprobe>
                """);

        assertEquals(1920, info.width());
        assertEquals(1080, info.height());
        var details = info.details().orElseThrow();
        assertEquals("1:1", details.pixelAspectRatio());
        assertEquals(List.of("Display Matrix", "Frame Cropping"), details.display().types());
        assertEquals(OptionalInt.of(-90), details.display().rotation());
        assertEquals(List.of(0, 65536, 0, -65536, 0, 0, 0, 0, 1 << 30), details.display().matrix());
        var video = details.tracks().getFirst();
        assertEquals(OptionalInt.of(0), video.index());
        assertEquals("avc1", video.tag());
        assertEquals("High", video.profile());
        assertTrue(video.additionalVideo().isEmpty());
        var audio = details.tracks().get(1);
        assertEquals(OptionalInt.of(1), audio.index());
        assertEquals("mp4a", audio.tag());
        assertEquals("LC", audio.profile());
        assertEquals("stereo", audio.channelLayout());
        var additionalVideo = details.tracks().getLast().additionalVideo().orElseThrow();
        assertEquals(OptionalInt.of(720), additionalVideo.width());
        assertEquals(OptionalInt.of(576), additionalVideo.height());
        assertEquals("16:15", additionalVideo.pixelAspectRatio());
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
        runFfmpeg("-f", "lavfi", "-i", "testsrc2=size=128x72:rate=25",
                "-f", "lavfi", "-i", "anullsrc=channel_layout=stereo:sample_rate=48000",
                "-t", "0.4", "-c:v", "mpeg4", "-c:a", "aac", unrotated.toString());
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
        assertEquals("1:1", details.pixelAspectRatio());
        assertEquals(List.of("Display Matrix"), details.display().types());
        assertEquals(OptionalInt.of(90), details.display().rotation());
        assertEquals(List.of(0, -65536, 0, 65536, 0, 0, 0, 0, 1 << 30), details.display().matrix());
        assertEquals(OptionalInt.of(0), details.tracks().getFirst().index());
        var audio = details.tracks().get(1);
        assertEquals(OptionalInt.of(1), audio.index());
        assertEquals("LC", audio.profile());
        assertEquals("stereo", audio.channelLayout());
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
