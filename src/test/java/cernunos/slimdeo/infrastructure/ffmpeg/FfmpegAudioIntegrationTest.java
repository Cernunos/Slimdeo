// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.AudioMode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void preservesPixelAacPacketTimestampsAndRejectsRemovingACapturePause() throws Exception {
        Path source = directory.resolve("capture-pause.m4a");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-f", "lavfi", "-i",
                "aevalsrc=0.4*sin(2*PI*440*t)|0.1*sin(2*PI*661*t):sample_rate=48000:duration=0.5:channel_layout=stereo",
                "-af", "atrim=end_sample=19456,asetpts=PTS+gte(N\\,3072)*0.125/TB", "-c:a", "aac", "-profile:a", "aac_low",
                "-use_editlist", "0", "-avoid_negative_ts", "make_zero", source.toString()), TIMEOUT);
        Path preserved = remuxAudio(source, "preserved.mka", List.of());
        Path retimed = remuxAudio(source, "retimed.mka",
                List.of("-bsf:a", "setts=ts=TS-gte(N\\,4)*0.125/TB:duration=1024"));

        assertEquals(AudioMode.COPY, FfmpegAudio.resolveForSource(AudioMode.AUTO, true));
        assertEquals(AudioMode.AUTO, FfmpegAudio.resolveForSource(AudioMode.AUTO, false));
        assertEquals(AudioMode.FLAC, FfmpegAudio.resolveForSource(AudioMode.FLAC, true));
        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> FfmpegAudio.encodingArguments(source, directory, AudioMode.FLAC, TIMEOUT));
        assertEquals(Reason.INVALID_AUDIO_TIMELINE, refusal.reason());
        assertTrue(matches(source, preserved, FfmpegCopiedAudio.Proof.PIXEL_CAMERA));
        assertFalse(matches(source, preserved, FfmpegCopiedAudio.Proof.AAC_MP4_OR_MATROSKA));
        assertFalse(matches(source, retimed, FfmpegCopiedAudio.Proof.PIXEL_CAMERA));
    }

    private Path remuxAudio(Path source, String name, List<String> options) throws Exception {
        Path output = directory.resolve(name);
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-copyts", "-start_at_zero",
                "-i", source.toString(), "-map", "0:a:0", "-c:a", "copy"));
        command.addAll(options);
        command.add(output.toString());
        MediaCommands.run(directory, command, TIMEOUT);
        return output;
    }

    private boolean matches(Path source, Path candidate, FfmpegCopiedAudio.Proof proof) throws Exception {
        return FfmpegCopiedAudio.matches(source, candidate, directory, audioTrack(source), audioTrack(candidate),
                BigDecimal.ZERO, BigDecimal.ZERO, proof, TIMEOUT);
    }

    private ProbeRows.Row audioTrack(Path source) throws Exception {
        String report = MediaCommands.run(directory, FfmpegTrackLayout.probe(source, "-select_streams", "a:0",
                "-show_data_hash", "SHA256", "-show_entries",
                "stream=codec_name,profile,sample_rate,channels,channel_layout,time_base,extradata_hash"
                        + ":stream_disposition"), TIMEOUT);
        try (var rows = new ProbeRows(report, "stream")) {
            return rows.next();
        }
    }
}
