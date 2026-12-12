// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import io.github.cernunos.slimdeo.domain.ChromaMeasurement;
import io.github.cernunos.slimdeo.domain.PublicationDecision;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.CheckResult;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.MediaCheck;
import io.github.cernunos.slimdeo.domain.PublicationPolicy;
import io.github.cernunos.slimdeo.domain.QualityTarget;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VmafChromaTest {
    private static final Duration TIMEOUT = Duration.ofMinutes(2);
    private static final List<String> SDR_TAGS = List.of("-colorspace", "bt709", "-color_trc", "bt709",
            "-color_primaries", "bt709", "-color_range", "tv");

    @TempDir
    Path directory;

    @Test
    void measuresTheMinimumForEachPlaneAcrossAllFrames() throws Exception {
        Path log = writeLog("""
                <frame frameNum="0" vmaf="99" psnr_cb="42" psnr_cr="31"/>
                <frame frameNum="1" vmaf="98" psnr_cb="32" psnr_cr="41"/>
                """);

        var full = VmafScorer.read(log, Coverage.FULL_FILE, Optional.of(Duration.ofMillis(40)));
        var excerpt = VmafScorer.read(log, Coverage.EXCERPTS, Optional.empty());

        assertEquals(new ChromaMeasurement(2, BigDecimal.valueOf(32), BigDecimal.valueOf(31)),
                full.chroma().orElseThrow());
        assertTrue(excerpt.chroma().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "psnr_cr=\"NaN\"", "psnr_cr=\"-0.1\"", "psnr_cr=\"1e-2147483647\""})
    void incompleteChromaDoesNotHideTheMeasuredVmaf(String lastPlane) throws Exception {
        Path log = writeLog("""
                <frame frameNum="0" vmaf="99" psnr_cb="42" psnr_cr="31"/>
                <frame frameNum="1" vmaf="98" psnr_cb="32" %s/>
                """.formatted(lastPlane));

        var report = VmafScorer.read(log, Coverage.FULL_FILE, Optional.of(Duration.ofMillis(40)));

        assertEquals(new BigDecimal("98.5"), report.measurement().score());
        assertEquals(2, report.frameCount());
        assertTrue(report.chroma().isEmpty());
    }

    @Test
    void rejectsAFrameGapEvenWhenBothChromaPlanesAreReported() throws Exception {
        Path log = writeLog("""
                <frame frameNum="0" vmaf="99" psnr_cb="42" psnr_cr="31"/>
                <frame frameNum="2" vmaf="98" psnr_cb="32" psnr_cr="41"/>
                """);

        assertThrows(IOException.class,
                () -> VmafScorer.read(log, Coverage.FULL_FILE, Optional.of(Duration.ofMillis(40))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"yuv420p", "yuv422p10le"})
    @EnabledIfSystemProperty(named = "av1.integration", matches = "true")
    void rejectsAColorlessCandidateWithAnOtherwiseEligibleScore(String pixelFormat) throws Exception {
        Path source = directory.resolve("reference.mkv");
        Path candidate = directory.resolve("without-chroma.mkv");
        var generate = new ArrayList<>(List.of("ffmpeg", "-nostdin", "-v", "error", "-xerror", "-n",
                "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=25", "-t", "2",
                "-c:v", "ffv1", "-pix_fmt", pixelFormat));
        generate.addAll(SDR_TAGS);
        generate.add(source.toString());
        MediaCommands.run(directory, generate, TIMEOUT);
        byte[] original = Files.readAllBytes(source);
        String center = pixelFormat.equals("yuv420p") ? "128" : "512";
        var encode = new ArrayList<>(List.of("ffmpeg", "-nostdin", "-v", "error", "-xerror", "-n",
                "-i", source.toString(), "-vf", "lutyuv=u=" + center + ":v=" + center,
                "-c:v", "libaom-av1", "-aom-params", "lossless=1", "-cpu-used", "8", "-threads", "2",
                "-crf", "0", "-b:v", "0", "-pix_fmt", pixelFormat));
        encode.addAll(SDR_TAGS);
        encode.add(candidate.toString());
        MediaCommands.run(directory, encode, TIMEOUT);

        var evidence = new FfmpegAv1Verifier().verify(source, candidate, directory);
        var quality = evidence.measurement().orElseThrow(() -> new AssertionError(evidence));
        var chroma = evidence.chroma().orElseThrow(() -> new AssertionError(evidence));

        assertEquals(OptionalLong.of(50), evidence.expectedFrameCount());
        assertEquals(OptionalLong.of(50), quality.frameCount());
        assertEquals(50, chroma.frameCount());
        assertEquals(CheckResult.PASSED, evidence.mediaChecks().get(MediaCheck.COLOR));
        assertTrue(evidence.candidateBytes() < evidence.sourceBytes(), evidence::toString);
        assertTrue(quality.score().compareTo(QualityTarget.VMAF_99.minimumScore()) >= 0, quality::toString);
        assertEquals(PublicationDecision.CHROMA_BELOW_THRESHOLD, PublicationPolicy.assess(QualityTarget.VMAF_99, evidence));
        assertArrayEquals(original, Files.readAllBytes(source));
    }

    private Path writeLog(String frames) throws IOException {
        return Files.writeString(directory.resolve("measurement.xml"), """
                <VMAF><frames>
                %s
                </frames><pooled_metrics><metric name="vmaf" mean="98.5"/></pooled_metrics></VMAF>
                """.formatted(frames));
    }
}
