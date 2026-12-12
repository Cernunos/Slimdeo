// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class Av1LegacySourceIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofMinutes(1);
    private static final int TARGET = 97;
    private static final int FRAME_COUNT = 50;

    @TempDir
    Path directory;

    @ParameterizedTest
    @CsvSource({"avi,mpeg4,pcm_s16le", "avi,mpeg4,silent", "asf,wmv2,pcm_s16le", "asf,wmv2,wmav2", "asf,wmv2,silent"})
    void convertsProgressiveLegacyVideoAndPreservesItsAudioTrack(String container, String codec, String audioCodec)
            throws Exception {
        // The suffix deliberately does not describe the file. The conversion must use the identified stream.
        Path source = fixture(container, codec, audioCodec);
        String originalSha = sha256(source);
        Path output = directory.resolve("verified.mkv");
        var converter = converter();

        var result = converter.convert(source, output, TARGET, AudioMode.AUTO, step -> { });

        assertTrue(result.published(), result::toString);
        var inputVideo = stream(source, "v:0");
        var outputVideo = stream(output, "v:0");
        assertEquals(codec, inputVideo.field("codec_name"));
        assertEquals("av1", outputVideo.field("codec_name"));
        assertEquals("progressive", outputVideo.field("field_order"));
        assertEquals("tv", outputVideo.field("color_range"));
        for (String field : List.of("width", "height", "sample_aspect_ratio", "r_frame_rate", "pix_fmt",
                "color_space", "color_transfer", "color_primaries", "chroma_location")) {
            assertEquals(inputVideo.field(field), outputVideo.field(field), field);
        }
        if ("silent".equals(audioCodec)) {
            assertNull(stream(output, "a:0"));
        } else {
            var outputAudio = stream(output, "a:0");
            assertEquals(audioCodec, outputAudio.field("codec_name"));
            assertEquals("1", outputAudio.field("channels"));
            assertEquals("48000", outputAudio.field("sample_rate"));
            assertEquals(decodedAudioHash(source), decodedAudioHash(output));
        }

        var report = VmafScorer.measure(source, output, directory, Coverage.FULL_FILE, TIMEOUT);
        var score = result.vmafScore().orElseThrow();
        assertEquals(FRAME_COUNT, report.frameCount());
        assertEquals(0, score.compareTo(report.measurement().score()));
        assertTrue(score.compareTo(BigDecimal.valueOf(TARGET)) >= 0);
        assertTrue(result.candidateBytes() < result.sourceBytes());

        String publishedSha = sha256(output);
        assertThrows(FileAlreadyExistsException.class,
                () -> converter.convert(source, output, TARGET, AudioMode.AUTO, step -> { }));
        assertEquals(originalSha, sha256(source));
        assertEquals(publishedSha, sha256(output));
        System.out.printf("Legacy %s/%s + %s: %d frames, VMAF %s, %d → %d bytes%n",
                container, codec, audioCodec, report.frameCount(), score, result.sourceBytes(), result.candidateBytes());
    }

    @ParameterizedTest
    @CsvSource({"avi,mpeg4", "asf,wmv2"})
    void neverPublishesTheDecodablePrefixOfATruncatedArchive(String container, String codec) throws Exception {
        Path truncated = fixture(container, codec, "pcm_s16le");
        try (FileChannel writer = FileChannel.open(truncated, StandardOpenOption.WRITE)) {
            writer.truncate(writer.size() * 3 / 4);
        }
        String truncatedSha = sha256(truncated);
        Path output = directory.resolve("incomplete.mkv");

        assertThrows(IOException.class, () -> converter().convert(truncated, output, TARGET, AudioMode.AUTO, step -> { }));
        assertFalse(Files.exists(output));
        assertEquals(truncatedSha, sha256(truncated));
    }

    @Test
    void rejectsACodecOutsideTheQualifiedContainerPair() throws Exception {
        Path source = fixture("avi", "wmv2", "pcm_s16le");
        Path output = directory.resolve("unsupported.mkv");

        assertThrows(UnsupportedSourceException.class,
                () -> converter().convert(source, output, TARGET, AudioMode.AUTO, step -> { }));
        assertFalse(Files.exists(output));
    }

    private static ConvertAv1 converter() {
        return new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(),
                new LocalConversionWorkspace(), new FfmpegToolsProbe());
    }

    private Path fixture(String container, String codec, String audioCodec) throws IOException, InterruptedException {
        Path source = directory.resolve("archive.data");
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-xerror", "-n",
                "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=25"));
        if (!"silent".equals(audioCodec)) {
            command.addAll(List.of("-f", "lavfi", "-i", "sine=frequency=370:sample_rate=48000",
                    "-c:a", audioCodec, "-b:a", "192k"));
        }
        command.addAll(List.of("-t", "2", "-c:v", codec, "-bf", "0", "-q:v", "1", "-pix_fmt", "yuv420p", "-f",
                container, source.toString()));
        MediaCommands.run(directory, command, TIMEOUT);
        return source;
    }

    private ProbeRows.Row stream(Path input, String selection) throws IOException, InterruptedException {
        String fields = "codec_name,width,height,sample_aspect_ratio,r_frame_rate,field_order,pix_fmt,"
                + "color_range,color_space,color_transfer,color_primaries,chroma_location,channels,sample_rate";
        String output = MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-select_streams", selection,
                "-show_entries", "stream=" + fields, "-of", "xml", input.toString()), TIMEOUT);
        try (var rows = new ProbeRows(output, "stream")) {
            return rows.next();
        }
    }

    private String decodedAudioHash(Path input) throws IOException, InterruptedException {
        return MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-xerror", "-i",
                input.toString(), "-map", "0:a:0", "-c:a", "pcm_s24le", "-f", "hash", "-hash", "SHA256", "-"),
                TIMEOUT).strip();
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest algorithm = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new DigestInputStream(Files.newInputStream(file), algorithm)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(algorithm.digest());
    }
}
