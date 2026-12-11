// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class Av1SourceCodecIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofMinutes(1);
    private static final int TARGET = 97;
    private static final int FRAME_COUNT = 50;

    @TempDir
    Path directory;

    @Test
    void convertsSdrHevcMp4AndPreservesTheAacProgramInFlac() throws Exception {
        Path source = fixture("source.mp4", List.of("-c:v", "libx265", "-preset", "ultrafast", "-x265-params",
                "lossless=1:pools=2:frame-threads=1:log-level=error",
                "-c:a", "aac", "-b:a", "128k"));
        assertEquals("hevc", codec(source, "v:0"));
        assertEquals("aac", codec(source, "a:0"));

        Path candidate = convert(source, "flac");

        // Compare the program declared by the MP4 duration, omitting trailing AAC padding.
        assertEquals(decodedAudioHash(source, List.of("-af", "atrim=end_sample=96000")),
                decodedAudioHash(candidate, List.of()));
    }

    @ParameterizedTest
    @CsvSource({"libopus,opus", "libvorbis,vorbis"})
    void convertsSdrVp9WebmAndCopiesTheEntireAudioProgram(String encoder, String audioCodec) throws Exception {
        Path source = fixture("source.webm", List.of("-c:v", "libvpx-vp9", "-lossless", "1",
                "-deadline", "realtime", "-cpu-used", "8", "-threads:v", "2",
                "-c:a", encoder, "-b:a", "128k"));
        assertEquals("vp9", codec(source, "v:0"));
        assertEquals(audioCodec, codec(source, "a:0"));

        Path candidate = convert(source, audioCodec);

        assertEquals(decodedAudioHash(source, List.of()), decodedAudioHash(candidate, List.of()));
    }

    private Path fixture(String filename, List<String> encoders) throws IOException, InterruptedException {
        Path source = directory.resolve(filename);
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-xerror", "-n",
                "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=25",
                "-f", "lavfi", "-i", "sine=frequency=370:sample_rate=48000", "-t", "2",
                "-vf", "setparams=range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709",
                "-pix_fmt", "yuv420p", "-color_range", "tv", "-color_primaries", "bt709",
                "-color_trc", "bt709", "-colorspace", "bt709", "-chroma_sample_location", "left"));
        command.addAll(encoders);
        command.add(source.toString());
        MediaCommands.run(directory, command, TIMEOUT);
        return source;
    }

    private Path convert(Path source, String audioCodec) throws Exception {
        byte[] original = Files.readAllBytes(source);
        Path output = directory.resolve("verified.mkv");
        var convert = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(),
                new LocalConversionWorkspace(), new FfmpegToolsProbe());

        var result = convert.convert(source, output, TARGET, AudioMode.AUTO, step -> { });

        assertTrue(result.published(), result::toString);
        assertEquals("av1", codec(output, "v:0"));
        assertEquals(audioCodec, codec(output, "a:0"));
        assertBt709(source);
        assertBt709(output);
        var report = VmafScorer.measure(source, output, directory, Coverage.FULL_FILE, TIMEOUT);
        assertEquals(FRAME_COUNT, report.frameCount());
        var score = result.vmafScore().orElseThrow();
        assertEquals(0, score.compareTo(report.measurement().score()));
        assertTrue(score.compareTo(BigDecimal.valueOf(TARGET)) >= 0);
        byte[] published = Files.readAllBytes(output);
        assertTrue(published.length < original.length);

        assertThrows(FileAlreadyExistsException.class,
                () -> convert.convert(source, output, TARGET, AudioMode.AUTO, step -> { }));
        assertArrayEquals(original, Files.readAllBytes(source));
        assertArrayEquals(published, Files.readAllBytes(output));
        return output;
    }

    private String codec(Path file, String selection) throws IOException, InterruptedException {
        return stream(file, selection, "codec_name").field("codec_name");
    }

    private void assertBt709(Path file) throws IOException, InterruptedException {
        String fields = "pix_fmt,color_range,color_space,color_transfer,color_primaries,chroma_location";
        var video = stream(file, "v:0", fields);
        assertEquals("yuv420p", video.field("pix_fmt"));
        assertEquals("tv", video.field("color_range"));
        assertEquals("bt709", video.field("color_space"));
        assertEquals("bt709", video.field("color_transfer"));
        assertEquals("bt709", video.field("color_primaries"));
        assertEquals("left", video.field("chroma_location"));
    }

    private ProbeRows.Row stream(Path file, String selection, String fields) throws IOException, InterruptedException {
        String output = MediaCommands.run(directory, List.of("ffprobe", "-v", "error",
                "-select_streams", selection, "-show_entries", "stream=" + fields, "-of", "xml",
                file.toString()), TIMEOUT);
        try (var rows = new ProbeRows(output, "stream")) {
            return rows.next();
        }
    }

    private String decodedAudioHash(Path file, List<String> filters) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-xerror", "-i",
                file.toString(), "-map", "0:a:0"));
        command.addAll(filters);
        command.addAll(List.of("-c:a", "pcm_s24le", "-f", "hash", "-hash", "SHA256", "-"));
        return MediaCommands.run(directory, command, TIMEOUT).strip();
    }
}
