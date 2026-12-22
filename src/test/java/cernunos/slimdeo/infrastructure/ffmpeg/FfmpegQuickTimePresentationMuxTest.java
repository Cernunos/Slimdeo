// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.domain.conversion.AudioMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FfmpegQuickTimePresentationMuxTest {
    @Test
    void refusesToRemuxTheOriginalThroughAHardLink(@TempDir Path directory) throws Exception {
        String original = "Source to preserve";
        Path source = Files.writeString(directory.resolve("original.mp4"), original);
        Path destination = directory.resolve("candidate.mkv");

        assertThrows(IOException.class, () -> FfmpegQuickTimePresentationMux.encode(source, destination, AudioMode.AUTO,
                Duration.ofSeconds(1), Optional.empty(), false, intermediate -> Files.createLink(intermediate, source)));

        assertEquals(original, Files.readString(source));
        assertFalse(Files.exists(destination));
        try (var files = Files.list(directory)) {
            assertEquals(List.of(source), files.toList());
        }
    }
}
