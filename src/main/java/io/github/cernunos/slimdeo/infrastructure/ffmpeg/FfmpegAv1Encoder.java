// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.LongConsumer;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.Av1Encoder;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;

/** Encodes Matroska candidates with SVT-AV1 and checks settings on short excerpts. */
public final class FfmpegAv1Encoder implements Av1Encoder {
    private static final int PRESET = 8;
    private static final long SAMPLE_MILLIS = 3000;
    private static final Duration SAMPLE_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration ENCODE_TIMEOUT = Duration.ofHours(6);

    @Override
    public BigDecimal sampleScore(Path source, Duration sourceDuration, Path workDirectory, int crf)
            throws IOException, InterruptedException {
        return sample(source, sourceDuration, workDirectory, crf).score();
    }

    @Override
    public Sample sample(Path source, Duration sourceDuration, Path workDirectory, int crf)
            throws IOException, InterruptedException {
        try (PreparedSamples samples = prepareSamples(source, sourceDuration, workDirectory)) {
            return samples.measure(crf);
        }
    }

    @Override
    public PreparedSamples prepareSamples(Path source, Duration sourceDuration, Path workDirectory)
            throws IOException, InterruptedException {
        long sourceMillis = sourceDuration.toMillis();
        if (sourceMillis <= 0) {
            throw new IOException("A positive source duration is required for sampling");
        }
        long sampleMillis = Math.min(SAMPLE_MILLIS, sourceMillis);
        long lastStart = sourceMillis - sampleMillis;
        FfmpegPictureFormat format = FfmpegPictureFormat.read(source, workDirectory);
        List<Long> sampleStarts = sourceMillis >= 4 * SAMPLE_MILLIS
                ? List.of(0L, lastStart / 2, lastStart)
                : List.of(lastStart / 2);
        var directory = new SampleDirectory(Files.createTempDirectory(workDirectory.toAbsolutePath(),
                "sample-references-"));
        try {
            var references = new ArrayList<Path>(sampleStarts.size());
            for (long start : sampleStarts) {
                Path reference = directory.path().resolve("reference-" + start + ".mkv");
                extractReference(source, reference, start, sampleMillis, format);
                references.add(reference);
            }
            return new PreparedReferences(directory, List.copyOf(references), sourceMillis, sampleMillis, format.normalized());
        } catch (IOException | InterruptedException | RuntimeException failure) {
            try {
                directory.close();
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    @Override
    public OptionalInt preset() {
        return OptionalInt.of(PRESET);
    }

    private static void extractReference(Path source, Path reference, long start, long length, FfmpegPictureFormat format)
            throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of(
                "ffmpeg", "-nostdin", "-hide_banner", "-v", "error", "-xerror", "-n",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-ss", seconds(start), "-noautorotate", "-i", source.toAbsolutePath().toString(),
                "-t", seconds(length), "-map", "0:V:0", "-map_chapters", "-1",
                "-c:v", "ffv1", "-fps_mode", "passthrough"));
        format.addOutputOptions(command);
        command.addAll(List.of("-f", "matroska", reference.toAbsolutePath().toString()));
        MediaCommands.run(reference.getParent(), command, SAMPLE_TIMEOUT);
    }

    private record PreparedReferences(SampleDirectory directory, List<Path> references, long sourceMillis,
                                      long sampleMillis, FfmpegPictureFormat format) implements PreparedSamples {
        @Override
        public Sample measure(int crf) throws IOException, InterruptedException {
            Path workDirectory = directory.path().getParent();
            try (var attempt = new SampleDirectory(Files.createTempDirectory(workDirectory, "sample-encoded-"))) {
                Path candidate = attempt.path().resolve("encoded.mkv");
                long frameCount = 0;
                BigDecimal weightedScore = BigDecimal.ZERO;
                BigDecimal encodedBytes = BigDecimal.ZERO;
                for (Path reference : references) {
                    encode(reference, candidate, crf, AudioMode.COPY, SAMPLE_TIMEOUT, format, null);
                    var report = VmafScorer.measureExcerpts(reference, candidate, attempt.path(), SAMPLE_TIMEOUT);
                    frameCount += report.frameCount();
                    weightedScore = weightedScore.add(report.measurement().score()
                            .multiply(BigDecimal.valueOf(report.frameCount())));
                    encodedBytes = encodedBytes.add(BigDecimal.valueOf(Files.size(candidate)));
                    Files.delete(candidate);
                }
                BigDecimal score = weightedScore.divide(BigDecimal.valueOf(frameCount), MathContext.DECIMAL128);
                BigDecimal sizeEstimate = encodedBytes.multiply(BigDecimal.valueOf(sourceMillis))
                        .divide(BigDecimal.valueOf(sampleMillis * references.size()), 0, RoundingMode.HALF_UP);
                OptionalLong estimatedBytes = sizeEstimate.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0
                        ? OptionalLong.empty() : OptionalLong.of(sizeEstimate.longValueExact());
                return new Sample(score, Optional.of(VmafScorer.observed(score, Coverage.EXCERPTS, frameCount)),
                        estimatedBytes);
            }
        }

        @Override
        public void close() throws IOException {
            directory.close();
        }
    }

    private record SampleDirectory(Path path) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            try (var files = Files.newDirectoryStream(path)) {
                for (Path file : files) {
                    Files.delete(file);
                }
            } catch (DirectoryIteratorException failure) {
                throw failure.getCause();
            }
            Files.delete(path);
        }
    }

    @Override
    public void encode(Path source, Path candidate, int crf) throws IOException, InterruptedException {
        encode(source, candidate, crf, AudioMode.COPY);
    }

    @Override
    public void encode(Path source, Path candidate, int crf, AudioMode audioMode)
            throws IOException, InterruptedException {
        encode(source, candidate, crf, audioMode, null);
    }

    @Override
    public void encode(Path source, Path candidate, int crf, AudioMode audioMode, LongConsumer encodedFrames)
            throws IOException, InterruptedException {
        var format = FfmpegPictureFormat.read(source, candidate.toAbsolutePath().getParent());
        encode(source, candidate, crf, audioMode, ENCODE_TIMEOUT, format, encodedFrames);
    }

    private static void encode(Path source, Path candidate, int crf, AudioMode audioMode, Duration timeout,
                               FfmpegPictureFormat format, LongConsumer encodedFrames)
            throws IOException, InterruptedException {
        if (crf < 1 || crf > 63) {
            throw new IllegalArgumentException("Expected an SVT-AV1 CRF between 1 and 63");
        }
        Path output = candidate.toAbsolutePath();
        var command = new ArrayList<>(List.of(
                "ffmpeg", "-nostdin", "-hide_banner", "-v", "error", "-xerror", "-n", "-copyts", "-start_at_zero",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-noautorotate", "-i", source.toAbsolutePath().toString(),
                "-map", "0:V:0", "-map", "0:a:0?", "-map_metadata", "0",
                "-c:v", "libsvtav1", "-preset", Integer.toString(PRESET), "-crf", Integer.toString(crf),
                "-svtav1-params", "lp=" + format.encodingParallelism(), "-fps_mode", "passthrough"));
        format.addOutputOptions(command);
        command.addAll(FfmpegAudio.encodingArguments(source, output.getParent(), audioMode, timeout));
        command.addAll(List.of("-f", "matroska", output.toString()));
        if (encodedFrames == null) {
            MediaCommands.run(output.getParent(), command, timeout);
        } else {
            MediaCommands.runReportingFrames(output.getParent(), command, timeout, encodedFrames);
        }
    }

    private static String seconds(long milliseconds) {
        return BigDecimal.valueOf(milliseconds, 3).toPlainString();
    }
}
