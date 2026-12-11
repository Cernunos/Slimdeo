// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import io.github.cernunos.slimdeo.application.Av1Encoder;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class Av1ConversionIntegrationTest {
    private static final String TEST_PATTERN = "testsrc2=size=320x180:rate=25";
    private static final int FULL_VIDEO_SECONDS = 4;
    @TempDir
    Path directory;

    @ParameterizedTest(name = "{0} points VMAF")
    @ValueSource(ints = {95, 97, 99})
    void publishesSmallerVerifiedAv1WithCopiedAudioAndPreservesTheOriginal(int target) throws Exception {
        Path source = fixture("entrée [originale].mkv", TEST_PATTERN, true, FULL_VIDEO_SECONDS);
        byte[] sourceBytes = Files.readAllBytes(source);
        Path destination = directory.resolve("sortie AV1.mkv");

        var result = conversion(new FfmpegAv1Encoder()).convert(source, destination, target, step -> { });

        assertTrue(result.published(), () -> result.rejectionCode() + " at " + result.vmafScore());
        assertEquals(target, result.targetVmaf());
        var reportedScore = result.vmafScore().orElseThrow();
        assertTrue(reportedScore.compareTo(BigDecimal.valueOf(target)) >= 0);
        assertTrue(Files.size(destination) < sourceBytes.length);
        assertEquals(Files.size(destination), result.candidateBytes());
        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        String codecs = MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-show_entries",
                "stream=codec_name", "-of", "csv=p=0", destination.toString()), Duration.ofSeconds(15));
        assertEquals(List.of("av1", "pcm_s16le"), codecs.lines().toList());
        assertEquals(audioHash(source), audioHash(destination));
        assertDirectoryContainsOnly(source, destination);

        var fullVideo = VmafScorer.measure(source, destination, directory, Coverage.FULL_FILE, Duration.ofMinutes(1));
        assertEquals(25L * FULL_VIDEO_SECONDS, fullVideo.frameCount());
        assertEquals(0, reportedScore.compareTo(fullVideo.measurement().score()));
        assertDirectoryContainsOnly(source, destination);
    }

    @ParameterizedTest(name = "{0} points VMAF")
    @ValueSource(ints = {95, 97, 99})
    void refusesToReplaceAFileCreatedDuringTheConversion(int target) throws Exception {
        Path source = fixture("source.mkv", TEST_PATTERN, false, FULL_VIDEO_SECONDS);
        byte[] sourceBytes = Files.readAllBytes(source);
        Path destination = directory.resolve("déjà présent.mkv");
        byte[] existingBytes = {41, 12, 31};

        assertThrows(FileAlreadyExistsException.class,
                () -> conversion(new FfmpegAv1Encoder()).convert(source, destination, target, step -> {
                    if (step == ConvertAv1.Step.PUBLISHING) {
                        try {
                            Files.write(destination, existingBytes, StandardOpenOption.CREATE_NEW);
                        } catch (IOException error) {
                            throw new UncheckedIOException(error);
                        }
                    }
                }));

        assertArrayEquals(existingBytes, Files.readAllBytes(destination));
        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        assertDirectoryContainsOnly(source, destination);
    }

    @Test
    void rejectsACandidateWhenTheFullVideoScoresBelowTheTarget() throws Exception {
        Path source = fixture("source.mkv", TEST_PATTERN, false);
        byte[] sourceBytes = Files.readAllBytes(source);
        Path unrelated = fixture("image uniforme.mkv", "color=c=gray:size=320x180:rate=25", false);
        Path destination = directory.resolve("rejetée.mkv");
        var encoder = new FfmpegAv1Encoder();
        Av1Encoder misleadingExcerpts = new Av1Encoder() {
            @Override
            public BigDecimal sampleScore(Path input, Duration duration, Path workDirectory, int crf) {
                return crf == 14 ? BigDecimal.valueOf(100) : BigDecimal.ZERO;
            }

            @Override
            public void encode(Path input, Path candidate, int crf) throws IOException, InterruptedException {
                encoder.encode(unrelated, candidate, crf);
            }
        };

        var result = conversion(misleadingExcerpts).convert(source, destination, step -> { });

        assertEquals("BELOW_QUALITY_TARGET", result.rejectionCode().orElseThrow());
        assertTrue(result.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(95)) < 0);
        assertFalse(Files.exists(destination));
        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        assertDirectoryContainsOnly(source, unrelated);
    }

    @Test
    void refusesToPublishAnEquallySizedCandidateEvenWithExcellentFullVideoQuality() throws Exception {
        Path fixture = fixture("fixture.mkv", TEST_PATTERN, false);
        Path source = directory.resolve("original AV1.mkv");
        new FfmpegAv1Encoder().encode(fixture, source, 24);
        byte[] sourceBytes = Files.readAllBytes(source);
        Path destination = directory.resolve("identical.mkv");
        Av1Encoder sameCandidate = new Av1Encoder() {
            @Override
            public BigDecimal sampleScore(Path input, Duration duration, Path workDirectory, int crf) {
                return BigDecimal.valueOf(100);
            }

            @Override
            public void encode(Path input, Path candidate, int crf) throws IOException {
                Files.copy(input, candidate);
            }
        };

        var result = conversion(sameCandidate).convert(source, destination, step -> { });

        assertEquals("NO_SIZE_GAIN", result.rejectionCode().orElseThrow());
        assertTrue(result.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(95)) >= 0);
        assertEquals(result.sourceBytes(), result.candidateBytes());
        assertFalse(Files.exists(destination));
        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        assertDirectoryContainsOnly(fixture, source);
    }

    @Test
    void refusesPlaylistInputWhoseVideoIsOutsideTheSelectedFile() throws Exception {
        Path video = fixture("clip.mkv", TEST_PATTERN, false);
        Path playlist = directory.resolve("playlist.ffconcat");
        Files.writeString(playlist, "ffconcat version 1.0\nfile 'clip.mkv'\n");
        Path destination = directory.resolve("sortie.mkv");

        IOException error = assertThrows(IOException.class,
                () -> conversion(new FfmpegAv1Encoder()).convert(playlist, destination, step -> { }));

        assertTrue(error.getMessage().contains("whitelist"), error::getMessage);
        assertFalse(Files.exists(destination));
        assertDirectoryContainsOnly(video, playlist);
    }

    private static ConvertAv1 conversion(Av1Encoder encoder) {
        return new ConvertAv1(encoder, new FfmpegAv1Verifier(), new LocalConversionWorkspace(), new FfmpegToolsProbe());
    }

    private Path fixture(String filename, String pattern, boolean audio) throws Exception {
        return fixture(filename, pattern, audio, 2);
    }

    private Path fixture(String filename, String pattern, boolean audio, int durationSeconds) throws Exception {
        Path source = directory.resolve(filename);
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-f", "lavfi", "-i", pattern));
        if (audio) {
            command.addAll(List.of("-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000", "-c:a", "pcm_s16le"));
        }
        command.addAll(List.of("-t", Integer.toString(durationSeconds), "-vf", "setsar=1", "-c:v", "ffv1", "-pix_fmt", "yuv420p",
                "-color_range", "tv", "-colorspace", "bt709", "-color_trc", "bt709", "-color_primaries", "bt709",
                "-chroma_sample_location", "left", source.toString()));
        Process ffmpeg = new ProcessBuilder(command).inheritIO().start();
        try {
            assertTrue(ffmpeg.waitFor(30, TimeUnit.SECONDS), "Synthetic video generation timed out");
            assertEquals(0, ffmpeg.exitValue(), "Could not generate the synthetic video");
        } finally {
            if (ffmpeg.isAlive()) {
                ffmpeg.destroyForcibly();
            }
        }
        return source;
    }

    private String audioHash(Path file) throws IOException, InterruptedException {
        return MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-i", file.toString(),
                "-map", "0:a:0", "-c:a", "copy", "-f", "hash", "-hash", "sha256", "-"), Duration.ofSeconds(15));
    }

    private void assertDirectoryContainsOnly(Path... expected) throws IOException {
        try (var files = Files.list(directory)) {
            assertEquals(List.of(expected).stream().sorted().toList(), files.sorted().toList());
        }
    }
}
