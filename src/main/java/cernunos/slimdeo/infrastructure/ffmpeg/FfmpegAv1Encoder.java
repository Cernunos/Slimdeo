// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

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
import cernunos.slimdeo.application.conversion.Av1Encoder;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

/** Encodes Matroska candidates and checks settings on short excerpts. */
public final class FfmpegAv1Encoder implements Av1Encoder {
    private static final int SVT_PRESET = 8;
    private static final int AOM_CPU_USED = 6;
    private static final int UHD_AOM_CPU_USED = 8;
    private static final String AOM_ENCODER = "libaom-av1";
    private static final long SAMPLE_MILLIS = 3000;
    private static final Duration SAMPLE_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration ENCODE_TIMEOUT = Duration.ofHours(6);
    private static final Duration UHD_422_ENCODE_TIMEOUT = Duration.ofHours(24);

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
        return prepareSamples(source, sourceDuration, workDirectory, VideoTreatment.PRESERVE);
    }

    @Override
    public PreparedSamples prepareSamples(Path source, Duration sourceDuration, Path workDirectory, VideoTreatment treatment)
            throws IOException, InterruptedException {
        return prepareSamples(source, sourceDuration, workDirectory, treatment, Optional.empty());
    }

    @Override
    public PreparedSamples prepareBoundedSamples(Path source, Duration sourceDuration, Path workDirectory,
                                                  VideoTreatment treatment) throws IOException, InterruptedException {
        return prepareSamples(source, sourceDuration, workDirectory, treatment, Optional.of(new BoundedSampleBudget()));
    }

    private static PreparedSamples prepareSamples(Path source, Duration sourceDuration, Path workDirectory,
                                                    VideoTreatment treatment, Optional<BoundedSampleBudget> budget)
            throws IOException, InterruptedException {
        long sourceMillis = sourceDuration.toMillis();
        if (sourceMillis <= 0) {
            throw new IOException("A positive source duration is required for sampling");
        }
        long sampleMillis = Math.min(SAMPLE_MILLIS, sourceMillis);
        long lastStart = sourceMillis - sampleMillis;
        var sourcePicture = budget.isPresent() ? BoundedSampleBudget.readSource(source, workDirectory)
                : FfmpegPictureFormat.readSource(source, workDirectory);
        var format = sourcePicture.picture();
        var display = QuickTimeDisplay.inspectSource(source, workDirectory, sourcePicture.video(), treatment);
        boolean preserveQuickTimeClock = quickTimeTimeline(source, display).isPresent();
        Optional<FfmpegLut> lut = FfmpegLut.prepare(treatment, workDirectory);
        List<Long> sampleStarts = sourceMillis >= 4 * SAMPLE_MILLIS
                ? List.of(0L, lastStart / 2, lastStart)
                : List.of(lastStart / 2);
        var directory = new SampleDirectory(Files.createTempDirectory(workDirectory.toAbsolutePath(),
                "sample-references-"));
        try {
            var references = new ArrayList<Path>(sampleStarts.size());
            for (long start : sampleStarts) {
                Path reference = directory.path().resolve("reference-" + start + ".mkv");
                extractReference(source, reference, start, sampleMillis, format, lut, display, preserveQuickTimeClock,
                        budget);
                references.add(reference);
            }
            var referenceFormat = lut.isPresent() ? format.rendered() : format.normalized();
            return new PreparedReferences(directory, List.copyOf(references), sourceMillis, sampleMillis, referenceFormat,
                    preserveQuickTimeClock, budget);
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
        return OptionalInt.of(SVT_PRESET);
    }

    @Override
    public OptionalInt preset(Path source, Path workDirectory) throws IOException, InterruptedException {
        return recipe(source, workDirectory).preset();
    }

    @Override
    public Recipe recipe(Path source, Path workDirectory) throws IOException, InterruptedException {
        return recipe(source, workDirectory, FfmpegPictureFormat.readSource(source, workDirectory));
    }

    @Override
    public Recipe recipeForBoundedAnalysis(Path source, Path workDirectory) throws IOException, InterruptedException {
        return recipe(source, workDirectory, BoundedSampleBudget.readSource(source, workDirectory));
    }

    private Recipe recipe(Path source, Path workDirectory, FfmpegPictureFormat.Source sourcePicture)
            throws IOException, InterruptedException {
        var format = sourcePicture.picture();
        // Change the recipe version when its encoding options or picture preparation change.
        if (format.isTenBit422()) {
            String id = format.isUhd422() ? "libaom-av1-422-uhd-v1" : "libaom-av1-422-v1";
            return new Recipe(OptionalInt.of(aomSpeed(format)), Optional.of(id));
        }
        var video = sourcePicture.video();
        boolean hasQuickTimeDisplay = QuickTimeDisplay.hasDisplayData(video);
        String id = "svt-av1-420-lp" + format.encodingParallelism()
                + (sourcePicture.usesDemuxerClock() ? "-demux-clock" : "")
                + (hasQuickTimeDisplay ? "-encoded-presentation-v1" : "-v1");
        if (hasQuickTimeDisplay && "1/600".equals(video.field("time_base"))) {
            var display = QuickTimeDisplay.inspectSource(source, workDirectory, video, VideoTreatment.PRESERVE);
            if (quickTimeTimeline(source, display).filter(QuickTimeVideoTimeline::fractionalCadence).isPresent()) {
                return new Recipe(preset(), Optional.of(id + "-fractional")).withAdditionalCrf(12);
            }
        }
        return new Recipe(preset(), Optional.of(id));
    }

    static void requireAvailable(FfmpegPictureFormat format, Path directory) throws IOException, InterruptedException {
        if (!format.isTenBit422()) {
            return;
        }
        var report = MediaCommands.run(directory, List.of("ffmpeg", "-hide_banner", "-h", "encoder=" + AOM_ENCODER),
                Duration.ofSeconds(10));
        if (!report.lines().map(String::strip).filter(line -> line.startsWith("Supported pixel formats:"))
                .anyMatch(line -> List.of(line.split("\\s+")).contains(format.pixels()))) {
            throw new UnsupportedSourceException(UnsupportedSourceException.Reason.AV1_422_ENCODER_UNAVAILABLE,
                    "10-bit 4:2:2 AV1 encoding requires libaom-av1 with yuv422p10le support.");
        }
    }

    private static void extractReference(Path source, Path reference, long start, long length, FfmpegPictureFormat format,
                                         Optional<FfmpegLut> lut, Optional<QuickTimeDisplay> display, boolean preserveQuickTimeClock,
                                         Optional<BoundedSampleBudget> budget)
            throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of(
                "ffmpeg", "-nostdin", "-hide_banner", "-v", "error", "-xerror", "-n",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-ss", seconds(start), "-noautorotate"));
        if (display.isPresent()) {
            addPresentationInputOptions(command);
        }
        command.addAll(List.of("-i", source.toAbsolutePath().toString(), "-t", seconds(length), "-map", "0:V:0", "-map_chapters", "-1",
                "-c:v", "ffv1", "-fps_mode", "passthrough"));
        if (preserveQuickTimeClock) {
            command.addAll(List.of("-enc_time_base:v", "demux"));
        }
        if (display.isPresent()) {
            addPresentationPictureOptions(command, format, display.orElseThrow());
        } else {
            addPictureOptions(command, format, lut);
        }
        command.addAll(List.of("-f", "matroska", reference.toAbsolutePath().toString()));
        if (budget.isPresent()) {
            budget.orElseThrow().extract(source, reference, start, length, command);
        } else {
            MediaCommands.run(lut.map(FfmpegLut::directory).orElseGet(reference::getParent), command, SAMPLE_TIMEOUT);
        }
    }

    private record PreparedReferences(SampleDirectory directory, List<Path> references, long sourceMillis,
                                      long sampleMillis, FfmpegPictureFormat format,
                                      boolean preserveQuickTimeClock,
                                      Optional<BoundedSampleBudget> budget) implements PreparedSamples {
        @Override
        public Sample measure(int crf) throws IOException, InterruptedException {
            Path workDirectory = directory.path().getParent();
            try (var attempt = new SampleDirectory(Files.createTempDirectory(workDirectory, "sample-encoded-"))) {
                Path candidate = attempt.path().resolve("encoded.mkv");
                long frameCount = 0;
                BigDecimal weightedScore = BigDecimal.ZERO;
                BigDecimal encodedBytes = BigDecimal.ZERO;
                for (Path reference : references) {
                    encode(reference, candidate, crf, AudioMode.COPY, timeout(), format, Optional.empty(), false,
                            preserveQuickTimeClock, null);
                    var report = VmafScorer.measureExcerpts(reference, candidate, attempt.path(), timeout(), format);
                    frameCount += report.frameCount();
                    weightedScore = weightedScore.add(report.measurement().score()
                            .multiply(BigDecimal.valueOf(report.frameCount())));
                    encodedBytes = encodedBytes.add(BigDecimal.valueOf(Files.size(candidate)));
                    Files.delete(candidate);
                }
                BigDecimal score = weightedScore.divide(BigDecimal.valueOf(frameCount), MathContext.DECIMAL128);
                var measurement = Optional.of(VmafScorer.observed(score, Coverage.EXCERPTS, frameCount));
                if (preserveQuickTimeClock) {
                    return new Sample(score, measurement, OptionalLong.empty());
                }
                BigDecimal sizeEstimate = encodedBytes.multiply(BigDecimal.valueOf(sourceMillis))
                        .divide(BigDecimal.valueOf(sampleMillis * references.size()), 0, RoundingMode.HALF_UP);
                OptionalLong estimatedBytes = sizeEstimate.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0
                        ? OptionalLong.empty() : OptionalLong.of(sizeEstimate.longValueExact());
                Optional<VideoMkvSample> videoMkvSample = encodedBytes.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0
                        ? Optional.empty()
                        : Optional.of(new VideoMkvSample(encodedBytes.longValueExact(), frameCount, references.size()));
                return new Sample(score, measurement, estimatedBytes, videoMkvSample);
            } catch (IOException failure) {
                throw budget.isPresent() ? budget.orElseThrow().classify(failure) : failure;
            }
        }

        private Duration timeout() throws IOException {
            return budget.isPresent() ? budget.orElseThrow().remaining() : SAMPLE_TIMEOUT;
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
        encode(source, candidate, crf, audioMode, VideoTreatment.PRESERVE, encodedFrames);
    }

    @Override
    public void encode(Path source, Path candidate, int crf, AudioMode audioMode, VideoTreatment treatment,
                       LongConsumer encodedFrames) throws IOException, InterruptedException {
        Path workDirectory = candidate.toAbsolutePath().getParent();
        var sourcePicture = FfmpegPictureFormat.readSource(source, workDirectory);
        var format = sourcePicture.picture();
        var display = QuickTimeDisplay.inspectSource(source, workDirectory, sourcePicture.video(), treatment);
        if (display.isPresent()) {
            var terminal = quickTimeTimeline(source, display).map(FfmpegAv1Encoder::terminal);
            FfmpegQuickTimeDisplayMux.encode(source, candidate.toAbsolutePath(), audioMode, ENCODE_TIMEOUT, terminal,
                    intermediate -> encodePresentation(source, intermediate, crf, format, display.orElseThrow(), encodedFrames));
            return;
        }
        var lut = FfmpegLut.prepare(treatment, workDirectory);
        Duration timeout = format.isUhd422() ? UHD_422_ENCODE_TIMEOUT : ENCODE_TIMEOUT;
        encode(source, candidate, crf, audioMode, timeout, format, lut, true, sourcePicture.usesDemuxerClock(), encodedFrames);
    }

    private static Optional<QuickTimeVideoTimeline> quickTimeTimeline(Path source, Optional<QuickTimeDisplay> display)
            throws IOException, InterruptedException {
        return display.isEmpty() ? Optional.empty() : QuickTimeVideoTimeline.inspect(source, display.orElseThrow());
    }

    private static FfmpegQuickTimeDisplayMux.Terminal terminal(QuickTimeVideoTimeline timeline) {
        var last = timeline.frames().getLast();
        BigDecimal ticksPerSecond = BigDecimal.valueOf(timeline.timescale());
        BigDecimal offset = BigDecimal.valueOf(last.pts()).divide(ticksPerSecond, MathContext.DECIMAL128);
        BigDecimal duration = BigDecimal.valueOf(last.duration()).divide(ticksPerSecond, MathContext.DECIMAL128);
        return new FfmpegQuickTimeDisplayMux.Terminal(offset, duration, timeline.frames().size());
    }

    private static void encodePresentation(Path source, Path intermediate, int crf, FfmpegPictureFormat format,
                                           QuickTimeDisplay display, LongConsumer encodedFrames)
            throws IOException, InterruptedException {
        requireCrf(crf);
        var command = new ArrayList<>(List.of("ffmpeg", "-nostdin", "-hide_banner", "-v", "error", "-xerror", "-n",
                "-copyts", "-start_at_zero", "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-noautorotate"));
        addPresentationInputOptions(command);
        command.addAll(List.of("-i", source.toAbsolutePath().toString(),
                "-map", "0:V:0", "-an", "-map_chapters", "-1", "-map_metadata", "-1", "-fps_mode", "passthrough",
                "-enc_time_base:v", "demux"));
        addEncodingOptions(command, format, crf);
        addPresentationPictureOptions(command, format, display);
        command.addAll(List.of("-f", "mp4", intermediate.toString()));
        runEncoder(intermediate.getParent(), command, ENCODE_TIMEOUT, encodedFrames);
    }

    private static void addPresentationInputOptions(List<String> command) {
        // The qualified filter applies the container geometry. Start from the source raster and clear its inherited matrix.
        command.addAll(List.of("-apply_cropping", "codec", "-display_rotation:v:0", "0"));
    }

    private static void addPresentationPictureOptions(List<String> command, FfmpegPictureFormat format, QuickTimeDisplay display) {
        String normalization = format.normalizationFilter();
        String filter = normalization.isEmpty() ? display.filter() : normalization + "," + display.filter();
        format.addOutputOptions(command, filter);
    }

    private static void encode(Path source, Path candidate, int crf, AudioMode audioMode, Duration timeout,
                               FfmpegPictureFormat format, Optional<FfmpegLut> lut, boolean includeSupplementaryTracks,
                               boolean usesDemuxerClock, LongConsumer encodedFrames)
            throws IOException, InterruptedException {
        requireCrf(crf);
        Path output = candidate.toAbsolutePath();
        var command = new ArrayList<>(List.of(
                "ffmpeg", "-nostdin", "-hide_banner", "-v", "error", "-xerror", "-n", "-copyts", "-start_at_zero",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-noautorotate"));
        if (format.isUhd422()) {
            command.addAll(List.of("-threads", Integer.toString(format.encodingParallelism())));
        }
        command.addAll(List.of("-i", source.toAbsolutePath().toString()));
        try (var subtitles = includeSupplementaryTracks ? FfmpegTextSubtitles.prepare(source, output.getParent())
                : FfmpegTextSubtitles.Prepared.NONE) {
            subtitles.addInputOptions(command);
            command.addAll(List.of("-map", "0:V:0", "-map", "0:a:0?", "-map_metadata", "0", "-fps_mode", "passthrough"));
            subtitles.addOutputOptions(command);
            if (usesDemuxerClock) {
                command.addAll(List.of("-enc_time_base:v", "demux"));
            }
            addEncodingOptions(command, format, crf);
            addPictureOptions(command, format, lut);
            command.addAll(FfmpegAudio.encodingArguments(source, output.getParent(), audioMode, timeout));
            List<Path> cameraFiles = includeSupplementaryTracks
                    ? FfmpegCameraTracks.addOutputOptions(command, source, output.getParent(), lut.isPresent())
                    : List.of();
            command.addAll(List.of("-f", "matroska", output.toString()));
            Path directory = lut.map(FfmpegLut::directory).orElseGet(output::getParent);
            runEncoder(directory, command, timeout, encodedFrames);
            for (Path cameraFile : cameraFiles) {
                Files.deleteIfExists(cameraFile);
            }
        }
    }

    private static void runEncoder(Path directory, List<String> command, Duration timeout, LongConsumer encodedFrames)
            throws IOException, InterruptedException {
        if (encodedFrames == null) {
            MediaCommands.run(directory, command, timeout);
        } else {
            MediaCommands.runReportingFrames(directory, command, timeout, encodedFrames);
        }
    }

    private static void requireCrf(int crf) {
        if (crf < 1 || crf > 63) {
            throw new IllegalArgumentException("Expected an AV1 CRF between 1 and 63");
        }
    }

    private static void addPictureOptions(List<String> command, FfmpegPictureFormat format, Optional<FfmpegLut> lut)
            throws UnsupportedSourceException {
        if (lut.isPresent()) {
            var rendering = lut.orElseThrow();
            format.rendered().addOutputOptions(command, rendering.filter(format));
            rendering.addOutputOptions(command);
        } else {
            format.addOutputOptions(command, format.normalizationFilter());
        }
    }

    private static void addEncodingOptions(List<String> command, FfmpegPictureFormat format, int crf) {
        if (format.isTenBit422()) {
            command.addAll(List.of("-c:v", AOM_ENCODER, "-profile:v", "2", "-cpu-used", Integer.toString(aomSpeed(format)),
                    "-b:v", "0", "-row-mt", "1", "-threads:v", Integer.toString(format.encodingParallelism())));
            if (format.isUhdOrLarger()) {
                // Avoid keeping a large lookahead buffer of uncompressed UHD 4:2:2 frames.
                command.addAll(List.of("-usage", "realtime", "-lag-in-frames", "0", "-tiles", "2x1"));
            }
        } else {
            command.addAll(List.of("-c:v", "libsvtav1", "-preset", Integer.toString(SVT_PRESET),
                    "-svtav1-params", "lp=" + format.encodingParallelism()));
        }
        command.addAll(List.of("-crf", Integer.toString(crf)));
    }

    private static int aomSpeed(FfmpegPictureFormat format) {
        return format.isUhdOrLarger() ? UHD_AOM_CPU_USED : AOM_CPU_USED;
    }

    private static String seconds(long milliseconds) {
        return BigDecimal.valueOf(milliseconds, 3).toPlainString();
    }
}
