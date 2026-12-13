// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class AacDecodedProofIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final BigDecimal MKV_TIME_BASE = new BigDecimal("0.001");
    private static final String CHANNELS = "0.4*sin(2*PI*440*t)|0.1*sin(2*PI*661*t)";

    @TempDir
    Path directory;

    @ParameterizedTest
    @ValueSource(ints = {32000, 44100, 48000})
    void acceptsMatchingDecodedSamplesAndVideoRelativeTimestamps(int sampleRate) throws Exception {
        Path source = createAudio("source", CHANNELS, sampleRate);
        Path shifted = directory.resolve("décalée.mka");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-itsoffset", "0.25",
                "-i", source.toString(), "-map", "0:a:0", "-c:a", "copy", shifted.toString()), TIMEOUT);

        assertTrue(matches(source, shifted, sampleRate, new BigDecimal("0.25")));
        assertFalse(matches(source, shifted, sampleRate, new BigDecimal("0.248")));
        assertNoFrameReports();
    }

    @Test
    void rejectsEqualLengthSwappedChannelsAndATruncatedTail() throws Exception {
        Path source = createAudio("source", CHANNELS, 48000);
        Path swapped = createAudio("inversée", "0.1*sin(2*PI*661*t)|0.4*sin(2*PI*440*t)", 48000);
        Path truncated = directory.resolve("tronquée.mka");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-i", source.toString(),
                "-t", "0.22", "-map", "0:a:0", "-c:a", "copy", truncated.toString()), TIMEOUT);

        assertFalse(matches(source, swapped, 48000, BigDecimal.ZERO));
        assertFalse(matches(source, truncated, 48000, BigDecimal.ZERO));
        assertNoFrameReports();
    }

    private Path createAudio(String name, String channels, int sampleRate) throws Exception {
        Path elementaryStream = directory.resolve(name + ".aac");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-f", "lavfi", "-i",
                "aevalsrc=" + channels + ":sample_rate=" + sampleRate + ":duration=0.4:channel_layout=stereo",
                "-c:a", "aac", "-profile:a", "aac_low", "-f", "adts", elementaryStream.toString()), TIMEOUT);
        Path mkv = directory.resolve(name + ".mka");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-i", elementaryStream.toString(),
                "-map", "0:a:0", "-c:a", "copy", "-bsf:a", "aac_adtstoasc", mkv.toString()), TIMEOUT);
        return mkv;
    }

    private boolean matches(Path source, Path candidate, int sampleRate, BigDecimal candidateVideoStart) throws Exception {
        return AacDecodedProof.matches(source, candidate, directory, BigDecimal.ZERO, candidateVideoStart,
                MKV_TIME_BASE, MKV_TIME_BASE, MKV_TIME_BASE, sampleRate, TIMEOUT);
    }

    private void assertNoFrameReports() throws Exception {
        try (var files = Files.list(directory)) {
            assertFalse(files.anyMatch(file -> file.getFileName().toString().endsWith(".xml")));
        }
    }
}
