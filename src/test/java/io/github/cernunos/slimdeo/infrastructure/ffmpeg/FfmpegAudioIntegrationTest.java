// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException.Reason;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class FfmpegAudioIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @TempDir
    Path directory;

    @Test
    void refusesToQuantizeAnAacTrackThatWouldClip() throws Exception {
        Path source = directory.resolve("crêtes AAC.m4a");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-f", "lavfi", "-i", "sine=frequency=770:sample_rate=48000:duration=0.3",
                "-af", "volume=12", "-c:a", "aac", "-b:a", "128k", source.toString()), TIMEOUT);

        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> FfmpegAudio.encodingArguments(source, directory, AudioMode.AUTO, TIMEOUT));

        assertEquals(Reason.AUDIO_CLIPPING, refusal.reason());
        assertEquals(List.of("-c:a", "copy"),
                FfmpegAudio.encodingArguments(source, directory, AudioMode.COPY, TIMEOUT));
    }

    @Test
    void refusesToQuantizeAnIntegerPcmTrackWiderThan24Bits() throws Exception {
        Path source = directory.resolve("PCM 32 bits.mov");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-f", "lavfi", "-i", "sine=frequency=770:sample_rate=48000:duration=0.3",
                "-c:a", "pcm_s32le", source.toString()), TIMEOUT);

        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> FfmpegAudio.encodingArguments(source, directory, AudioMode.FLAC, TIMEOUT));
        assertEquals(Reason.UNSUPPORTED_AUDIO_FORMAT, refusal.reason());
    }
}
