// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class PreparedSamplesIntegrationTest {
    @TempDir
    Path directory;

    @Test
    void measuresTwoRecipesFromOneSetOfReferencesAndRemovesOnlyItsTemporaryFiles() throws Exception {
        Path source = directory.resolve("original avec audio.mkv");
        Duration duration = Duration.ofSeconds(13);
        MediaCommands.run(directory, List.of("ffmpeg", "-nostdin", "-v", "error", "-n", "-f", "lavfi",
                "-i", "testsrc2=size=256x144:rate=25", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                "-t", Long.toString(duration.toSeconds()), "-c:v", "ffv1", "-c:a", "pcm_s16le", source.toString()),
                Duration.ofSeconds(30));
        byte[] sourceBytes = Files.readAllBytes(source);
        Path staging = Files.createDirectory(directory.resolve("staging"));
        Path other = Files.writeString(staging.resolve("other-work.txt"), "preserve me");
        var encoder = new FfmpegAv1Encoder();
        var single = encoder.sample(source, duration, staging, 32);

        try (var samples = encoder.prepareSamples(source, duration, staging)) {
            // Only the adapter is exercised here. It measures the prepared references without reopening the fixture.
            Path relocated = Files.move(source, directory.resolve("moved test fixture.mkv"));
            try {
                assertThrows(IllegalArgumentException.class, () -> samples.measure(0));
                var reused = samples.measure(32);
                var higherQuality = samples.measure(20);
                assertEquals(single.measurement(), reused.measurement());
                assertEquals(OptionalLong.of(225), reused.measurement().orElseThrow().frameCount());
                assertTrue(reused.estimatedVideoBytes().orElseThrow() > 0);
                assertTrue(reused.estimatedVideoBytes().orElseThrow() < higherQuality.estimatedVideoBytes().orElseThrow());
            } finally {
                Files.move(relocated, source);
            }
        }

        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        assertThrows(IOException.class, () -> encoder.prepareSamples(directory.resolve("missing.mkv"), duration, staging));
        assertEquals("preserve me", Files.readString(other));
        try (var remaining = Files.list(staging)) {
            assertEquals(List.of(other), remaining.toList());
        }
    }
}
