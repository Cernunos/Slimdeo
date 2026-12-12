// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import io.github.cernunos.slimdeo.application.PassagePreview.Position;
import io.github.cernunos.slimdeo.application.PassageReport;
import io.github.cernunos.slimdeo.domain.PublicationDecision;
import io.github.cernunos.slimdeo.domain.PublicationPolicy;
import io.github.cernunos.slimdeo.domain.QualityTarget;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class Av1FidelityIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofMinutes(2);

    @TempDir
    Path directory;

    @ParameterizedTest
    @CsvSource({"0, ELIGIBLE", "3, CHROMA_BELOW_THRESHOLD"})
    void showsTheLocalDefectAndRejectsStrongChromaDamageEvenAtTarget(int chromaRadius,
                                                                   PublicationDecision decision) throws Exception {
        Path source = directory.resolve("reference.mkv");
        MediaCommands.run(directory, List.of("ffmpeg", "-nostdin", "-v", "error", "-xerror", "-n",
                "-f", "lavfi", "-i", "testsrc2=size=256x144:rate=25", "-t", "30",
                "-c:v", "ffv1", "-pix_fmt", "yuv420p", "-colorspace", "bt709", "-color_trc", "bt709",
                "-color_primaries", "bt709", "-color_range", "tv", "-chroma_sample_location", "left",
                source.toString()), TIMEOUT);
        byte[] original = Files.readAllBytes(source);
        Path candidate = directory.resolve("one-blurred-second.mkv");
        MediaCommands.run(directory, List.of("ffmpeg", "-nostdin", "-v", "error", "-xerror", "-n",
                "-i", source.toString(), "-vf",
                "boxblur=luma_radius=3:luma_power=1:chroma_radius=" + chromaRadius + ":enable='gte(t,11)*lt(t,12)'",
                "-c:v", "libsvtav1", "-preset", "8", "-crf", "10", "-svtav1-params", "lp=4",
                "-pix_fmt", "yuv420p", "-fps_mode", "passthrough", candidate.toString()), TIMEOUT);

        var target = QualityTarget.VMAF_97;
        var evidence = new FfmpegAv1Verifier().verify(source, candidate, directory);
        var measurement = evidence.measurement().orElseThrow(() -> new AssertionError(evidence));
        var passage = measurement.passages().orElseThrow();

        assertEquals(Coverage.FULL_FILE, measurement.coverage());
        assertEquals(OptionalLong.of(750), measurement.frameCount());
        assertTrue(evidence.candidateBytes() < evidence.sourceBytes(), evidence::toString);
        assertTrue(measurement.score().compareTo(target.minimumScore()) >= 0, measurement::toString);
        assertTrue(passage.percentile5().compareTo(target.minimumScore()) >= 0, passage::toString);
        assertEquals(decision, PublicationPolicy.assess(target, evidence), evidence::toString);
        assertEquals(Duration.ofSeconds(1), passage.duration());
        assertTrue(passage.worstScore().compareTo(BigDecimal.valueOf(80)) < 0, passage::toString);
        Duration middleOfBlur = Duration.ofMillis(11_500);
        assertTrue(passage.start().compareTo(middleOfBlur) <= 0, passage::toString);
        assertTrue(passage.start().plus(passage.duration()).compareTo(middleOfBlur) > 0, passage::toString);
        if (decision == PublicationDecision.ELIGIBLE) {
            var report = new PassageReport(passage.percentile5(), passage.worstScore(), passage.start(),
                    passage.duration(), passage.firstFrame(), passage.frameCount());
            byte[] candidateBefore = Files.readAllBytes(candidate);
            var comparison = new FfmpegPassagePreview().compare(source, candidate, report, Position.MIDDLE);
            assertTrue(comparison.offset().compareTo(Duration.ofSeconds(11)) >= 0);
            assertTrue(comparison.offset().compareTo(Duration.ofSeconds(12)) < 0);
            assertFalse(Arrays.equals(comparison.sourcePng(), comparison.outputPng()));
            assertArrayEquals(candidateBefore, Files.readAllBytes(candidate));
        }
        assertArrayEquals(original, Files.readAllBytes(source));
    }
}
