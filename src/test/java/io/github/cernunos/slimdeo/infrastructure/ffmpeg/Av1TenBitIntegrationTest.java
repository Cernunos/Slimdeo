// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.CheckResult;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.MediaCheck;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class Av1TenBitIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofMinutes(1);
    private static final Duration SOURCE_DURATION = Duration.ofMillis(1240);
    private static final String SDR = "colorspace=bt709:color_primaries=bt709:color_trc=bt709";
    private static final String HDR = "colorspace=bt2020nc:color_primaries=bt2020:color_trc=smpte2084";
    private static final int QUALITY_TARGET = 97;
    private static final long FRAMES = 62;

    @TempDir
    Path directory;

    @ParameterizedTest
    @CsvSource({"tv,99", "pc,95"})
    void publishesSmallerTenBitSdrWithOriginalRangeAndFullFileQuality(String range, int target) throws Exception {
        Path source = source("source 10 bits.mkv", range, SDR);
        Path candidate = directory.resolve("sortie AV1.mkv");
        byte[] original = Files.readAllBytes(source);
        var converter = converter();

        var result = converter.convert(source, candidate, target, AudioMode.COPY, step -> { });

        assertTrue(result.published(), result::toString);
        assertTrue(Files.size(candidate) < original.length);
        assertVideo(source, "ffv1", range);
        assertVideo(candidate, "av1", range);
        assertEquals(videoTimeline(source), videoTimeline(candidate));
        assertEquals(decodedAudioHash(source), decodedAudioHash(candidate));
        var measured = nativeTenBitVmaf(source, candidate);
        assertEquals(FRAMES, measured.frameCount());
        assertTrue(measured.measurement().score().compareTo(BigDecimal.valueOf(target)) >= 0);
        assertEquals(0, measured.measurement().score().compareTo(result.vmafScore().orElseThrow()));

        byte[] published = Files.readAllBytes(candidate);
        assertThrows(FileAlreadyExistsException.class,
                () -> converter.convert(source, candidate, target, AudioMode.COPY, step -> { }));
        assertArrayEquals(published, Files.readAllBytes(candidate));
        assertArrayEquals(original, Files.readAllBytes(source));
    }

    @ParameterizedTest
    @ValueSource(strings = {"tv", "pc"})
    void keepsTheDecodedTenBitSamplesInLosslessReferences(String range) throws Exception {
        Path source = source("source pour extraits.mkv", range, SDR);
        Path working = Files.createDirectory(directory.resolve("extraits"));

        try (var samples = new FfmpegAv1Encoder().prepareSamples(source, SOURCE_DURATION, working)) {
            try (var files = Files.walk(working)) {
                var references = files.filter(Files::isRegularFile).toList();
                assertEquals(1, references.size());
                Path reference = references.getFirst();
                assertVideo(reference, "ffv1", range);
                assertEquals(decodedVideoHash(source, range), decodedVideoHash(reference, range));
            }
            assertEquals(FRAMES, samples.measure(26).measurement().orElseThrow().frameCount().orElseThrow());
        }
    }

    @Test
    void publishesUhdTenBitSdrAt50FramesPerSecond() throws Exception {
        Path source = source("source UHD.mkv", "tv", SDR, "3840x2160", "0.12");
        Path candidate = directory.resolve("sortie UHD.mkv");
        byte[] original = Files.readAllBytes(source);

        var result = converter().convert(source, candidate, QUALITY_TARGET, AudioMode.COPY, step -> { });

        assertTrue(result.published(), result::toString);
        assertTrue(Files.size(candidate) < original.length);
        assertTrue(result.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(QUALITY_TARGET)) >= 0);
        assertVideo(candidate, "av1", "tv", 3840, 2160);
        var sourceTimeline = videoTimeline(source);
        assertEquals(6, sourceTimeline.size());
        assertEquals(sourceTimeline, videoTimeline(candidate));
        assertEquals(decodedAudioHash(source), decodedAudioHash(candidate));
        assertArrayEquals(original, Files.readAllBytes(source));
    }

    @Test
    void rejectsTenBitHdrBeforePublication() throws Exception {
        Path source = source("source HDR PQ.mkv", "tv", HDR);
        byte[] original = Files.readAllBytes(source);
        Path candidate = directory.resolve("sortie.mkv");

        var rejection = assertThrows(UnsupportedSourceException.class,
                () -> converter().convert(source, candidate, QUALITY_TARGET, AudioMode.COPY, step -> { }));

        assertEquals(UnsupportedSourceException.Reason.UNSUPPORTED_COLOR_TRANSFER, rejection.reason());
        assertFalse(Files.exists(candidate));
        assertArrayEquals(original, Files.readAllBytes(source));
    }

    @Test
    void rejectsAnEightBitCandidateForATenBitSourceBeforeMeasuringVmaf() throws Exception {
        Path source = source("source 10 bits.mkv", "tv", SDR);
        Path changed = directory.resolve("sortie réduite à 8 bits.mkv");
        ffmpeg("-i", source.toString(), "-map", "0:v:0", "-map", "0:a:0", "-c:v", "libsvtav1", "-preset", "8",
                "-crf", "26", "-svtav1-params", "lp=4", "-pix_fmt", "yuv420p", "-color_range", "tv", "-c:a", "copy",
                changed.toString());

        var evidence = new FfmpegAv1Verifier().verify(source, changed, directory);

        assertEquals(CheckResult.FAILED, evidence.mediaChecks().get(MediaCheck.COLOR));
        assertTrue(evidence.measurement().isEmpty());
    }

    private Path source(String name, String range, String colorTags) throws IOException, InterruptedException {
        return source(name, range, colorTags, "352x288", "1.24");
    }

    private Path source(String name, String range, String colorTags, String dimensions, String duration)
            throws IOException, InterruptedException {
        String luma = "pc".equals(range) ? "mod(X+Y*2+N*7\\,1024)" : "64+mod(X+Y*2+N*7\\,877)";
        // Generate values at 10-bit precision so a conversion through 8 bits changes the decoded hash.
        String picture = "nullsrc=s=" + dimensions + ":r=50,format=yuv420p10le,geq=lum=" + luma
                + ":cb=512+mod(X+N*4\\,40):cr=512+mod(Y-N\\,40),setsar=1,setparams=range=" + range + ":" + colorTags;
        Path source = directory.resolve(name);
        ffmpeg("-f", "lavfi", "-i", picture, "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                "-t", duration, "-c:v", "ffv1", "-pix_fmt", "+yuv420p10le", "-color_range", range,
                "-chroma_sample_location", "left", "-c:a", "pcm_s16le", source.toString());
        return source;
    }

    private void assertVideo(Path file, String codec, String range) throws IOException, InterruptedException {
        assertVideo(file, codec, range, 352, 288);
    }

    private void assertVideo(Path file, String codec, String range, int width, int height)
            throws IOException, InterruptedException {
        String fields = "codec_name,pix_fmt,width,height,r_frame_rate,color_range,color_space,color_transfer,"
                + "color_primaries,chroma_location";
        String xml = MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-select_streams", "v:0",
                "-show_entries", "stream=" + fields, "-of", "xml", file.toString()), TIMEOUT);
        try (var rows = new ProbeRows(xml, "stream")) {
            var video = rows.next();
            List<String> actual = Arrays.stream(fields.split(",")).map(video::field).toList();
            assertEquals(List.of(codec, "yuv420p10le", Integer.toString(width), Integer.toString(height), "50/1",
                    range, "bt709", "bt709", "bt709", "left"), actual);
        }
    }

    private List<String> videoTimeline(Path file) throws IOException, InterruptedException {
        String xml = MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-select_streams", "v:0",
                "-show_entries", "frame=pts_time,duration_time", "-of", "xml", file.toString()), TIMEOUT);
        var timestamps = new ArrayList<String>();
        try (var frames = new ProbeRows(xml, "frame")) {
            for (var frame = frames.next(); frame != null; frame = frames.next()) {
                timestamps.add(frame.field("pts_time") + " / " + frame.field("duration_time"));
            }
        }
        return timestamps;
    }

    private String decodedVideoHash(Path file, String range) throws IOException, InterruptedException {
        return ffmpeg("-noauto_conversion_filters", "-i", file.toString(), "-map", "0:v:0", "-c:v", "rawvideo",
                "-pix_fmt", "+yuv420p10le", "-color_range", range, "-f", "hash", "-hash", "sha256", "-");
    }

    private String decodedAudioHash(Path file) throws IOException, InterruptedException {
        return ffmpeg("-i", file.toString(), "-map", "0:a:0", "-c:a", "pcm_s16le",
                "-f", "hash", "-hash", "sha256", "-");
    }

    private VmafScorer.Report nativeTenBitVmaf(Path source, Path candidate) throws IOException, InterruptedException {
        String filter = "[0:v]settb=1/25,setpts=N[dist];[1:v]settb=1/25,setpts=N[ref];"
                + "[dist][ref]libvmaf=model=version=vmaf_v0.6.1:n_subsample=1:shortest=1:repeatlast=0:n_threads=4"
                + ":log_fmt=xml:log_path=native-vmaf.xml";
        ffmpeg("-noauto_conversion_filters", "-i", candidate.toString(), "-i", source.toString(),
                "-lavfi", filter, "-an", "-fps_mode", "passthrough", "-enc_time_base", "filter", "-f", "null", "-");
        return VmafScorer.read(directory.resolve("native-vmaf.xml"), Coverage.FULL_FILE, Optional.empty());
    }

    private String ffmpeg(String... arguments) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-xerror", "-n"));
        command.addAll(List.of(arguments));
        return MediaCommands.run(directory, command, TIMEOUT);
    }

    private static ConvertAv1 converter() {
        return new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(), new LocalConversionWorkspace(),
                new FfmpegToolsProbe());
    }
}
