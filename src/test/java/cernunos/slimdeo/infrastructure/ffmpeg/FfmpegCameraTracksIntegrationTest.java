// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.DetectedTrack;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class FfmpegCameraTracksIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofMinutes(2);
    private static final String TIMECODE = "01:12:34:43";

    @TempDir
    Path directory;

    @Test
    void publishesSonyLike422WithTimecodeAndSignalProvenance() throws Exception {
        Path source = timedSource("caméra avec timecode.mp4");
        Path candidate = directory.resolve("sortie caméra.mkv");
        byte[] sourceBytes = Files.readAllBytes(source);

        var result = converter().convert(source, candidate, 95, AudioMode.COPY, step -> { });

        assertTrue(result.published(), result::toString);
        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        assertTrue(Files.size(candidate) < sourceBytes.length);
        var video = report(candidate, "-select_streams", "v:0", "-show_entries",
                "stream=codec_name,profile,pix_fmt,color_range:stream_tags=timecode");
        assertTrue(video.contains("profile=\"Professional\""), video);
        assertTrue(video.contains("pix_fmt=\"yuv422p10le\""), video);
        assertTrue(video.contains("color_range=\"tv\""), video);
        assertTrue(video.contains("key=\"TIMECODE\" value=\"" + TIMECODE + "\""), video);
        assertArchive(source, candidate, "tmcd");
    }

    @Test
    void archivesOpaqueRtmdSamplesWithoutInventingAClockLabel() throws Exception {
        Path source = timedSource("conteneur pour simulation.mp4");
        Path retypedSource = directory.resolve("caméra avec métadonnées opaques.mp4");
        byte[] bytes = retypeTrack(source, retypedSource, "rtmd");
        Path candidate = directory.resolve("sortie avec archive.mkv");

        var result = converter().convert(retypedSource, candidate, 95, AudioMode.COPY, step -> { });

        assertTrue(result.published(), result::toString);
        assertArchive(retypedSource, candidate, "rtmd");
        var video = report(candidate, "-select_streams", "v:0", "-show_entries", "stream_tags=timecode");
        assertFalse(video.contains("key=\"TIMECODE\""), video);
        assertArrayEquals(bytes, Files.readAllBytes(retypedSource));
    }

    @Test
    void identifiesAnUnqualifiedDataTrackAndRefusesToConvertIt() throws Exception {
        Path source = directory.resolve("synthetic additional track.mp4");
        retypeTrack(timedSource("timecode track.mp4"), source, "gpmd");
        assertAdditionalTrackRefused(source, new DetectedTrack("data", "bin_data", "gpmd"));
    }

    @Test
    void identifiesAnUnqualifiedSubtitleTrackAndRefusesToConvertIt() throws Exception {
        Path subtitles = Files.writeString(directory.resolve("subtitles.srt"),
                "1\n00:00:00,000 --> 00:00:01,000\nSubtitle fixture\n");
        Path source = directory.resolve("synthetic subtitle track.mov");
        ffmpeg("-f", "lavfi", "-i", "testsrc2=size=128x96:rate=25", "-i", subtitles.toString(), "-t", "1",
                "-c:v", "libx264", "-c:s", "mov_text", source.toString());

        assertAdditionalTrackRefused(source, new DetectedTrack("subtitle", "mov_text", "text"));
    }

    private void assertAdditionalTrackRefused(Path source, DetectedTrack track) throws IOException {
        byte[] original = Files.readAllBytes(source);
        Path candidate = directory.resolve("no output.mkv");

        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> converter().convert(source, candidate, 95, AudioMode.COPY, step -> { }));

        assertEquals(UnsupportedSourceException.Reason.ADDITIONAL_TRACK, refusal.reason());
        assertEquals(track, refusal.detectedTrack().orElseThrow());
        assertFalse(Files.exists(candidate));
        assertArrayEquals(original, Files.readAllBytes(source));
    }

    @Test
    void refusesToVerifyAnOutputThatLostItsCameraArchive() throws Exception {
        Path source = timedSource("original.mp4");
        Path converted = directory.resolve("sortie vérifiée.mkv");
        assertTrue(converter().convert(source, converted, 95, AudioMode.COPY, step -> { }).published());
        Path withoutArchive = directory.resolve("archive écartée.mkv");
        ffmpeg("-i", converted.toString(), "-map", "0:v:0", "-map", "0:a:0", "-c", "copy", withoutArchive.toString());
        Path verifyDirectory = Files.createDirectory(directory.resolve("vérification"));

        var evidence = new FfmpegAv1Verifier().verify(source, withoutArchive, verifyDirectory, AudioMode.COPY);

        assertEquals(CheckResult.FAILED, evidence.mediaChecks().get(MediaCheck.TRACKS));
        assertEquals(CheckResult.FAILED, evidence.mediaChecks().get(MediaCheck.CAMERA_ARCHIVE));
        assertEquals(PublicationDecision.CAMERA_ARCHIVE_CHANGED, PublicationPolicy.assess(QualityTarget.VMAF_95, evidence));
        assertTrue(evidence.measurement().isEmpty());
    }

    private Path timedSource(String name) throws IOException, InterruptedException {
        Path source = directory.resolve(name);
        String picture = "testsrc2=size=352x288:rate=50,format=yuv422p10le,"
                + "setparams=range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709:chroma_location=left";
        ffmpeg("-f", "lavfi", "-i", picture, "-f", "lavfi", "-i", "sine=sample_rate=48000", "-t", "0.60",
                "-c:v", "ffv1", "-pix_fmt", "+yuv422p10le", "-color_range", "tv", "-c:a", "pcm_s16le",
                "-strict", "experimental", "-movflags", "use_metadata_tags", "-timecode", TIMECODE,
                "-metadata", "capture_gamma=S-Log3", "-metadata", "capture_gamut=S-Gamut3.Cine", source.toString());
        return source;
    }

    private void assertArchive(Path source, Path candidate, String type) throws IOException, InterruptedException {
        Path archive = directory.resolve("camera-data.zip");
        ffmpeg("-dump_attachment:t:0", archive.toString(), "-i", candidate.toString(), "-map", "0:v:0",
                "-c:v", "copy", "-frames:v", "0", "-f", "null", "-");
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            String sourceTags = read(zip, "source-metadata.xml");
            assertTrue(sourceTags.contains("S-Log3"), sourceTags);
            String cameraTracks = read(zip, "data-tracks.xml");
            assertTrue(cameraTracks.contains("codec_tag_string=\"" + type + "\""), cameraTracks);
            assertEquals(report(source, "-select_streams", "d", "-show_streams", "-show_packets", "-show_data"), cameraTracks);
        }
    }

    private static String read(ZipFile zip, String name) throws IOException {
        try (var input = zip.getInputStream(zip.getEntry(name))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static boolean matches(byte[] bytes, int offset, byte[] pattern) {
        for (int index = 0; index < pattern.length; index++) {
            if (bytes[offset + index] != pattern[index]) {
                return false;
            }
        }
        return true;
    }

    private static byte[] retypeTrack(Path source, Path destination, String tag) throws IOException {
        byte[] bytes = Files.readAllBytes(source);
        // Change the synthetic sample entry tag; the packet payload is still synthetic timecode.
        byte[] timecodeTag = "tmcd".getBytes(StandardCharsets.US_ASCII);
        byte[] replacement = tag.getBytes(StandardCharsets.US_ASCII);
        for (int offset = 0; offset <= bytes.length - timecodeTag.length; offset++) {
            if (matches(bytes, offset, timecodeTag)) {
                System.arraycopy(replacement, 0, bytes, offset, replacement.length);
            }
        }
        Files.write(destination, bytes);
        return bytes;
    }

    private static ConvertAv1 converter() {
        return new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(), new LocalConversionWorkspace(),
                new FfmpegToolsProbe());
    }

    private String report(Path file, String... options) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("ffprobe", "-v", "error", "-show_optional_fields", "always",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS));
        command.addAll(List.of(options));
        command.addAll(List.of("-of", "xml", "-i", file.toString()));
        return MediaCommands.run(directory, command, TIMEOUT);
    }

    private void ffmpeg(String... arguments) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-xerror", "-n"));
        command.addAll(List.of(arguments));
        MediaCommands.run(directory, command, TIMEOUT);
    }
}
