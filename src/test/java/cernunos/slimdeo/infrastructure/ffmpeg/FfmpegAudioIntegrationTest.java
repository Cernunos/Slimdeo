// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;

import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.sha256;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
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
        assertTrue(matches(source, preserved, FfmpegCopiedAudio.Proof.AAC_PACKET_CLOCK));
        assertFalse(matches(source, preserved, FfmpegCopiedAudio.Proof.AAC_MP4_OR_MATROSKA));
        assertFalse(matches(source, retimed, FfmpegCopiedAudio.Proof.AAC_PACKET_CLOCK));
    }

    @ParameterizedTest
    @CsvSource({"24000,108", "48000,446"})
    void automaticAudioPreservesAQualifiedH264PortraitWithAnAacCaptureGap(int rate, int lead) throws Exception {
        Path source = h264PortraitWithCaptureGap(rate, lead);
        var converter = BoundedH264AnalysisIntegrationTest.converter();
        byte[] sourceDigest = sha256(source);
        assertEquals(Integer.toString(lead),
                FfmpegTrackLayout.read(source, directory, false).audio().orElseThrow().field("start_pts"));
        Path output = directory.resolve("portrait-av1.mkv");

        var result = converter.convert(source, output, 97, AudioMode.AUTO, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertTrue(result.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(97)) >= 0);
        assertTrue(Files.size(output) < Files.size(source));
        assertEquals(Optional.of("aac"), result.outputAudioCodec());
        assertTrue(result.publicationReceipt().isPresent());
        assertArrayEquals(sourceDigest, sha256(source));
        for (var explicitMode : List.of(AudioMode.FLAC, AudioMode.PCM)) {
            var refusal = assertThrows(UnsupportedSourceException.class,
                    () -> FfmpegAudio.encodingArguments(source, directory, explicitMode, TIMEOUT));
            assertEquals(Reason.INVALID_AUDIO_TIMELINE, refusal.reason());
        }

        Path retimed = directory.resolve("portrait-retimed.mkv");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-i", output.toString(), "-map", "0", "-c", "copy",
                "-bsf:a", "setts=ts=TS-gte(N\\,4)*0.125/TB", retimed.toString()), TIMEOUT);
        var proof = new FfmpegAv1Verifier().verify(source, retimed, directory, AudioMode.AUTO);
        assertEquals(CheckResult.FAILED, proof.mediaChecks().get(MediaCheck.AUDIO_COPY));
    }

    private Path h264PortraitWithCaptureGap(int rate, int lead) throws Exception {
        int samples = rate * 8 / 5 / 1024 * 1024;
        String packetClock = "atrim=end_sample=" + samples + ",asetpts=PTS+" + (1024 + lead)
                + "+gte(N\\,3072)*0.125/TB";
        Path raster = directory.resolve("capture.mp4");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=60:duration=1.8",
                "-f", "lavfi", "-i", "aevalsrc=0.25*sin(2*PI*440*t)|0.1*sin(2*PI*661*t):s=" + rate + ":d=1.6",
                "-map", "1:a:0", "-map", "0:v:0",
                "-vf", "setsar=0,setparams=range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709",
                "-af", packetClock,
                "-c:v", "libx264", "-profile:v", "high", "-preset", "fast", "-crf", "5", "-threads:v", "2", "-bf", "0",
                "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "128k", "-use_editlist", "1", "-movie_timescale", "48000",
                "-video_track_timescale", "90000", raster.toString()), TIMEOUT);
        Path source = directory.resolve("portrait.mp4");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-copyts", "-start_at_zero", "-display_rotation:v:0", "-90", "-i", raster.toString(), "-map", "0",
                "-c", "copy", "-use_editlist", "1", "-movie_timescale", "48000",
                "-video_track_timescale", "90000", source.toString()), TIMEOUT);
        omitIdentityVideoEdit(source);
        return source;
    }

    private static void omitIdentityVideoEdit(Path source) throws IOException {
        try (var file = new RandomAccessFile(source.toFile(), "rw")) {
            var movie = box(file, 0, file.length(), "moov");
            var audio = box(file, movie.payload(), movie.end(), "trak");
            var video = box(file, audio.end(), movie.end(), "trak");
            var edit = box(file, video.payload(), video.end(), "edts");
            var list = box(file, edit.payload(), edit.end(), "elst");
            assertEquals(0, IsoMediaBoxes.readUint(file, list, 0));
            assertEquals(1, IsoMediaBoxes.readUint(file, list, 4));
            assertEquals(0, IsoMediaBoxes.readUint(file, list, 12));
            // FFmpeg writes an identity video edit alongside the required initial audio offset.
            file.seek(edit.offset() + Integer.BYTES);
            file.writeInt(IsoMediaBoxes.type("free"));
        }
    }

    private static IsoMediaBoxes.Box box(RandomAccessFile file, long start, long end, String fourcc) throws IOException {
        for (long offset = start; offset < end; ) {
            var box = IsoMediaBoxes.header(file, offset, end);
            if (box.type() == IsoMediaBoxes.type(fourcc)) {
                return box;
            }
            offset = box.end();
        }
        throw new IOException("Fixture box not found: " + fourcc);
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
