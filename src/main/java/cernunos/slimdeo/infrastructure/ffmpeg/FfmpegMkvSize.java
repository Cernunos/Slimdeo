// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.Av1Encoder.VideoMkvSample;
import cernunos.slimdeo.application.conversion.MkvSizeEstimate;
import cernunos.slimdeo.application.conversion.MkvSizeEstimate.Unavailable;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Projects the muxed excerpts to one MKV header and includes the size of the copied track. */
final class FfmpegMkvSize {
    private static final long VIDEO_HEADER_BYTES = 640;
    private static final long AUDIO_TRACK_BYTES = 128;
    private static final long QUALIFIED_AAC_SAMPLES_PER_PACKET = 1024;
    private static final long MAX_AUDIO_BYTES = 128L * 1024 * 1024;
    private static final Duration AUDIO_TIMEOUT = Duration.ofSeconds(30);
    // On the calibration split, restarting the encoder for short excerpts inflated the projected video payload.
    private static final BigDecimal EXTRAPOLATION_FACTOR = new BigDecimal("0.92");
    private static final BigDecimal VIDEO_MARGIN = new BigDecimal("0.22");
    private static final BigDecimal AUDIO_MARGIN = new BigDecimal("0.02");

    private FfmpegMkvSize() {
    }

    static boolean supports(Row video, Optional<Row> audio, boolean supportedContainer, AudioMode audioMode) {
        return supportedContainer && "h264".equals(video.field("codec_name")) && "yuv420p".equals(video.field("pix_fmt"))
                && "bt709".equals(video.field("color_transfer")) && "bt709".equals(video.field("color_space"))
                && "bt709".equals(video.field("color_primaries"))
                && audio.filter(track -> audioMode != AudioMode.COPY
                        || !FfmpegCopiedAudio.isStereoAacForAnalysis(track)).isEmpty();
    }

    static MkvSizeEstimate estimate(Path source, Path directory, Optional<Row> copiedAudio, boolean mp4,
                                    long fullFrames, VideoMkvSample sample) throws InterruptedException {
        long sampledVideoBytes = sample.encodedBytes() - VIDEO_HEADER_BYTES * sample.excerpts();
        if (sampledVideoBytes <= 0 || fullFrames < sample.frames()) {
            return Unavailable.MEASUREMENT_UNAVAILABLE;
        }
        try {
            if (mp4 && copiedAudio.isPresent() && !hasQualifiedMp4Audio(source, directory, copiedAudio.orElseThrow())) {
                return Unavailable.OUTSIDE_PROFILE;
            }
            long audioBytes = copiedAudio.isPresent() ? measureAudio(source, directory) + AUDIO_TRACK_BYTES : 0;
            var videoPayload = BigDecimal.valueOf(sampledVideoBytes).multiply(BigDecimal.valueOf(fullFrames))
                    .divide(BigDecimal.valueOf(sample.frames()), MathContext.DECIMAL128);
            if (fullFrames > sample.frames()) {
                videoPayload = videoPayload.multiply(EXTRAPOLATION_FACTOR);
            }
            var video = videoPayload.add(BigDecimal.valueOf(VIDEO_HEADER_BYTES));
            var audio = BigDecimal.valueOf(audioBytes);
            var central = video.add(audio);
            var margin = video.multiply(VIDEO_MARGIN).add(audio.multiply(AUDIO_MARGIN));
            return new MkvSizeEstimate.Range(central.subtract(margin).setScale(0, RoundingMode.FLOOR).longValueExact(),
                    central.setScale(0, RoundingMode.HALF_UP).longValueExact(),
                    central.add(margin).setScale(0, RoundingMode.CEILING).longValueExact());
        } catch (IOException | ArithmeticException unavailable) {
            if (Thread.interrupted()) {
                throw new InterruptedException("MKV size estimation interrupted");
            }
            return Unavailable.MEASUREMENT_UNAVAILABLE;
        }
    }

    private static boolean hasQualifiedMp4Audio(Path source, Path directory, Row audio)
            throws IOException, InterruptedException {
        long duration = audio.number("duration_ts");
        long packetSamples = QUALIFIED_AAC_SAMPLES_PER_PACKET;
        if (!"0".equals(audio.field("start_pts")) || !("1/" + audio.field("sample_rate")).equals(audio.field("time_base"))
                || duration <= 0 || duration % packetSamples != 0
                || (!audio.field("nb_frames").isEmpty() && audio.number("nb_frames") != duration / packetSamples)) {
            return false;
        }
        var report = MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-err_detect", "explode",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-select_streams", "a:0", "-read_intervals", "%+#1", "-show_entries",
                "packet=pts,duration,flags:packet_side_data=side_data_type,skip_samples,discard_padding",
                "-of", "xml", "-i", source.toAbsolutePath().toString()), AUDIO_TIMEOUT);
        try (var packets = new ProbeRows(report, "packet")) {
            var first = packets.next();
            return first != null && "0".equals(first.field("pts")) && "K__".equals(first.field("flags"))
                    && Long.toString(packetSamples).equals(first.field("duration")) && first.sideData().isEmpty()
                    && packets.next() == null;
        }
    }

    private static long measureAudio(Path source, Path directory) throws IOException, InterruptedException {
        // ADTS keeps the copied AAC payload and adds seven framing bytes per packet, close to a Matroska block.
        long bytes = MediaCommands.countOutput(directory, List.of(
                "ffmpeg", "-nostdin", "-hide_banner", "-v", "error", "-xerror",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-i", source.toAbsolutePath().toString(), "-map", "0:a:0", "-map_metadata", "-1", "-map_chapters", "-1",
                "-c:a", "copy", "-f", "adts", "pipe:1"), AUDIO_TIMEOUT, MAX_AUDIO_BYTES);
        if (bytes <= 0) {
            throw new IOException("The AAC track returned no packet data");
        }
        return bytes;
    }
}
