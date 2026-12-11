// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class Av1MeasurementsIntegrationTest {
    @TempDir
    Path directory;

    @Test
    void measuresAndDistinguishesTheExcerptAndTheCompleteVideo() throws Exception {
        Path source = directory.resolve("reference.mkv");
        MediaCommands.run(directory, List.of("ffmpeg", "-nostdin", "-v", "error", "-f", "lavfi",
                "-i", "testsrc2=size=320x180:rate=25", "-t", "4", "-c:v", "ffv1", source.toString()),
                Duration.ofSeconds(30));
        var encoder = new FfmpegAv1Encoder();
        var verifier = new FfmpegAv1Verifier();
        Duration duration = verifier.validateSource(source, directory);

        var excerpt = encoder.sample(source, duration, directory, 32);
        Path candidate = directory.resolve("candidate.mkv");
        encoder.encode(source, candidate, 32);
        var full = verifier.verify(source, candidate, directory).measurement().orElseThrow();

        assertEquals(OptionalInt.of(8), encoder.preset());
        var sampleMeasurement = excerpt.measurement().orElseThrow();
        assertEquals(excerpt.score(), sampleMeasurement.score());
        assertEquals(Coverage.EXCERPTS, sampleMeasurement.coverage());
        assertTrue(sampleMeasurement.passages().isEmpty());
        // The middle three seconds start between source frames at 25 fps.
        assertEquals(OptionalLong.of(74), sampleMeasurement.frameCount());
        assertEquals(Coverage.FULL_FILE, full.coverage());
        assertEquals(OptionalLong.of(100), full.frameCount());
        assertEquals(sampleMeasurement.modelName(), full.modelName());
        assertEquals(sampleMeasurement.modelVersion(), full.modelVersion());
        var passage = full.passages().orElseThrow();
        assertEquals(Duration.ofSeconds(1), passage.duration());
        assertEquals(25, passage.frameCount());
        assertTrue(passage.firstFrame() + passage.frameCount() <= full.frameCount().orElseThrow());
    }
}
