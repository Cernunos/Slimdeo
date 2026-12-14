// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Compares the complete decoded signal and its presentation against the verified video origins. */
final class AacDecodedProof {
    private static final int PCM_BYTES_PER_STEREO_SAMPLE = 2 * Float.BYTES;

    enum SourceDuration {
        DECODED_SAMPLES, PACKET_BOUNDARIES
    }

    private AacDecodedProof() {
    }

    static boolean matches(Path source, Path candidate, Path directory,
                           BigDecimal sourceVideoStart, BigDecimal candidateVideoStart,
                           BigDecimal sourceAudioTimeBase, BigDecimal candidateAudioTimeBase,
                           BigDecimal tolerance, int sampleRate, Duration timeout)
            throws IOException, InterruptedException {
        return matches(source, candidate, directory, sourceVideoStart, candidateVideoStart, sourceAudioTimeBase,
                candidateAudioTimeBase, tolerance, sampleRate, timeout, SourceDuration.DECODED_SAMPLES);
    }

    static boolean matches(Path source, Path candidate, Path directory,
                           BigDecimal sourceVideoStart, BigDecimal candidateVideoStart,
                           BigDecimal sourceAudioTimeBase, BigDecimal candidateAudioTimeBase,
                           BigDecimal tolerance, int sampleRate, Duration timeout, SourceDuration sourceDuration)
            throws IOException, InterruptedException {
        long samples;
        try (var sourceFrames = new FrameReport(Files.createTempFile(directory, "source-aac-frames-", ".xml"));
             var candidateFrames = new FrameReport(Files.createTempFile(directory, "candidate-aac-frames-", ".xml"))) {
            reportFrames(source, directory, sourceFrames.path(), timeout);
            reportFrames(candidate, directory, candidateFrames.path(), timeout);
            var sourceClock = new AudioClock(sourceAudioTimeBase, sourceVideoStart);
            var candidateClock = new AudioClock(candidateAudioTimeBase, candidateVideoStart);
            samples = matchingSamples(sourceFrames.path(), candidateFrames.path(), sourceClock, candidateClock,
                    tolerance, BigDecimal.valueOf(sampleRate), sourceDuration);
        }
        if (samples == 0 || samples > Long.MAX_VALUE / PCM_BYTES_PER_STEREO_SAMPLE) {
            return false;
        }
        long pcmBytes = samples * PCM_BYTES_PER_STEREO_SAMPLE;
        var sourcePcm = digestPcm(source, directory, timeout);
        return sourcePcm.bytes() == pcmBytes && sourcePcm.equals(digestPcm(candidate, directory, timeout));
    }

    private static void reportFrames(Path input, Path directory, Path output, Duration timeout)
            throws IOException, InterruptedException {
        MediaCommands.runToFile(directory, List.of("ffprobe", "-v", "error", "-err_detect", "explode",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-select_streams", "a:0", "-show_entries",
                "frame=pts,duration,pkt_duration,nb_samples,sample_fmt,channels,channel_layout",
                "-of", "xml", "-i", input.toAbsolutePath().toString()), timeout, output);
    }

    private static long matchingSamples(Path sourceReport, Path candidateReport, AudioClock sourceClock,
                                        AudioClock candidateClock, BigDecimal tolerance, BigDecimal sampleRate,
                                        SourceDuration sourceDuration)
            throws IOException, InterruptedException {
        try (var sourceFrames = new ProbeRows(sourceReport, "frame");
             var candidateFrames = new ProbeRows(candidateReport, "frame")) {
            long total = 0;
            for (Row source = sourceFrames.next(); source != null; ) {
                Row candidate = candidateFrames.next();
                if (candidate == null) {
                    return 0;
                }
                Row next = sourceFrames.next();
                long samples = source.number("nb_samples");
                if (samples <= 0 || samples != candidate.number("nb_samples")
                        || !isStereoFloat(source) || !isStereoFloat(candidate)) {
                    return 0;
                }
                BigDecimal duration = BigDecimal.valueOf(samples).divide(sampleRate, MathContext.DECIMAL128);
                // Equal sample counts at the same rate also preserve the end of each decoded block.
                if (!close(sourceClock.relativePts(source), candidateClock.relativePts(candidate), tolerance)
                        || !consistentSourceDuration(source, next, sourceClock, duration, tolerance, sourceDuration)
                        || !consistentDuration(candidate, candidateClock.timeBase(), duration, tolerance)) {
                    return 0;
                }
                total = Math.addExact(total, samples);
                source = next;
            }
            return candidateFrames.next() == null ? total : 0;
        } catch (ArithmeticException invalidLength) {
            throw new IOException("The decoded AAC sample count cannot be represented", invalidLength);
        }
    }

    private static boolean consistentSourceDuration(Row frame, Row next, AudioClock clock, BigDecimal duration,
                                                    BigDecimal tolerance, SourceDuration sourceDuration)
            throws IOException {
        return consistentDuration(frame, clock.timeBase(), duration, tolerance)
                || (sourceDuration == SourceDuration.PACKET_BOUNDARIES && next != null
                && consistentDuration(frame, clock.timeBase(),
                        clock.relativePts(next).subtract(clock.relativePts(frame)), tolerance));
    }

    private static boolean isStereoFloat(Row row) {
        String format = row.field("sample_fmt");
        return "2".equals(row.field("channels")) && "stereo".equals(row.field("channel_layout"))
                && ("fltp".equals(format) || "flt".equals(format));
    }

    private static boolean consistentDuration(Row frame, BigDecimal timeBase, BigDecimal decodedDuration,
                                              BigDecimal tolerance) throws IOException {
        if (frame.field("duration").isEmpty() && frame.field("pkt_duration").isEmpty()) {
            return true;
        }
        long ticks = frame.duration();
        return ticks > 0 && close(timeBase.multiply(BigDecimal.valueOf(ticks)), decodedDuration, tolerance);
    }

    private static boolean close(BigDecimal first, BigDecimal second, BigDecimal tolerance) {
        return first.subtract(second).abs().compareTo(tolerance) <= 0;
    }

    private static MediaCommands.OutputDigest digestPcm(Path input, Path directory, Duration timeout)
            throws IOException, InterruptedException {
        // The PCM encoder packs the native floating-point samples without selecting a rate or a channel remapping.
        // Any frames dropped after an input format change make the PCM byte count disagree with the frame report.
        return MediaCommands.hashOutput(directory, List.of("ffmpeg", "-nostdin", "-hide_banner", "-v", "error",
                "-xerror", "-err_detect", "explode", "-drop_changed:a:0", "1",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-i", input.toAbsolutePath().toString(), "-map", "0:a:0", "-c:a", "pcm_f32le",
                "-f", "f32le", "pipe:1"), timeout);
    }

    private record AudioClock(BigDecimal timeBase, BigDecimal videoOrigin) {
        BigDecimal relativePts(Row frame) throws IOException {
            return timeBase.multiply(BigDecimal.valueOf(frame.number("pts"))).subtract(videoOrigin);
        }
    }

    private record FrameReport(Path path) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            Files.deleteIfExists(path);
        }
    }
}
