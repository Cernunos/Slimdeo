// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.LongConsumer;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import io.github.cernunos.slimdeo.domain.ChromaMeasurement;
import io.github.cernunos.slimdeo.domain.VmafMeasurement;

/** Runs the same VMAF model for excerpts and full verification. */
final class VmafScorer {
    private static final String MODEL_VERSION = "vmaf_v0.6.1";

    private VmafScorer() {
    }

    record Report(VmafMeasurement measurement, Optional<ChromaMeasurement> chroma) {
        long frameCount() {
            return measurement.frameCount().orElseThrow();
        }
    }

    static VmafMeasurement observed(BigDecimal score, VmafMeasurement.Coverage coverage, long frameCount) {
        return new VmafMeasurement("vmaf", MODEL_VERSION, score, coverage, OptionalLong.of(frameCount));
    }

    static Report measure(Path source, Path candidate, Path workDirectory, VmafMeasurement.Coverage coverage,
                          Duration timeout) throws IOException, InterruptedException {
        var format = FfmpegPictureFormat.read(source, workDirectory);
        return measure(source, candidate, workDirectory, coverage, timeout, Optional.empty(),
                format.normalizationFilter(), format.isUhd422(), null);
    }

    static Report measureExcerpts(Path source, Path candidate, Path workDirectory, Duration timeout,
                                  FfmpegPictureFormat format)
            throws IOException, InterruptedException {
        // The FFV1 reference already uses the canonical sample format with its original bit depth and range.
        return measure(source, candidate, workDirectory, VmafMeasurement.Coverage.EXCERPTS, timeout,
                Optional.empty(), "", format.isUhd422(), null);
    }

    static Report measureFullVideo(Path source, Path candidate, Path workDirectory, Duration timeout, Duration framePeriod,
                                   FfmpegPictureFormat format, long frameCount, LongConsumer measuredFrames)
            throws IOException, InterruptedException {
        return measureFullVideo(source, candidate, workDirectory, timeout, framePeriod, format, frameCount, measuredFrames,
                Optional.empty());
    }

    static Report measureFullVideo(Path source, Path candidate, Path workDirectory, Duration timeout, Duration framePeriod,
                                   FfmpegPictureFormat format, long frameCount, LongConsumer measuredFrames,
                                   Optional<FfmpegLut> lut) throws IOException, InterruptedException {
        String filter = lut.isPresent() ? lut.orElseThrow().filter(format) : format.normalizationFilter();
        return measure(source, candidate, lut.map(FfmpegLut::directory).orElse(workDirectory),
                VmafMeasurement.Coverage.FULL_FILE, timeout, Optional.of(framePeriod), filter, format.isUhd422(), frames -> {
                    if (frames <= frameCount) {
                        measuredFrames.accept(frames);
                    }
                });
    }

    private static Report measure(Path source, Path candidate, Path workDirectory, VmafMeasurement.Coverage coverage,
                                  Duration timeout, Optional<Duration> framePeriod, String normalizeReference,
                                  boolean limitParallelism, LongConsumer measuredFrames)
            throws IOException, InterruptedException {
        Path log = Files.createTempFile(workDirectory, "vmaf-", ".xml");
        // The verifier checks native timestamps separately. Here each decoded frame is
        // compared with the reference frame at the same index, regardless of muxer rounding.
        String referenceFilters = normalizeReference.isEmpty() ? "" : normalizeReference + ",";
        int vmafThreads = limitParallelism ? 2 : 4;
        // Measure the native chroma planes on those same aligned frames and the same LUT reference.
        String chromaFeature = framePeriod.isPresent() && coverage == VmafMeasurement.Coverage.FULL_FILE
                ? ":feature=name=psnr" : "";
        String filter = "[0:v]settb=1/25,setpts=N[dist];"
                + "[1:v]" + referenceFilters + "settb=1/25,setpts=N[ref];"
                + "[dist][ref]libvmaf=model=version=" + MODEL_VERSION + chromaFeature
                + ":n_subsample=1:shortest=1:repeatlast=0:n_threads=" + vmafThreads
                + ":log_fmt=xml:log_path=" + log.getFileName();
        var command = new ArrayList<>(List.of(
                "ffmpeg", "-nostdin", "-hide_banner", "-v", "error", "-xerror", "-noauto_conversion_filters"));
        addInput(command, candidate, limitParallelism);
        addInput(command, source, limitParallelism);
        command.addAll(List.of("-lavfi", filter, "-an", "-fps_mode", "passthrough",
                "-enc_time_base", "filter", "-f", "null", "-"));
        if (measuredFrames == null) {
            MediaCommands.run(workDirectory, command, timeout);
        } else {
            MediaCommands.runReportingFrames(workDirectory, command, timeout, measuredFrames);
        }
        Report report = read(log, coverage, framePeriod);
        Files.delete(log);
        return report;
    }

    private static void addInput(List<String> command, Path input, boolean limitParallelism) {
        command.addAll(List.of("-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-noautorotate"));
        if (limitParallelism) {
            command.addAll(List.of("-threads", "1"));
        }
        command.addAll(List.of("-i", input.toAbsolutePath().toString()));
    }

    static Report read(Path log, VmafMeasurement.Coverage coverage, Optional<Duration> framePeriod)
            throws IOException, InterruptedException {
        var accumulator = framePeriod.filter(period -> coverage == VmafMeasurement.Coverage.FULL_FILE)
                .map(VmafPassageAccumulator::new);
        var chroma = coverage == VmafMeasurement.Coverage.FULL_FILE ? new ChromaMinima() : null;
        var factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try (var input = Files.newInputStream(log)) {
            var reader = factory.createXMLStreamReader(input);
            BigDecimal mean = null;
            long frameCount = 0;
            try {
                while (reader.hasNext()) {
                    if (Thread.interrupted()) {
                        throw new InterruptedException();
                    }
                    if (reader.next() != XMLStreamConstants.START_ELEMENT) {
                        continue;
                    }
                    if (reader.getLocalName().equals("frame")) {
                        String number = reader.getAttributeValue(null, "frameNum");
                        if (!Long.toString(frameCount).equals(number)) {
                            throw new IOException("VMAF did not report a continuous frame sequence");
                        }
                        BigDecimal score = readScore(reader.getAttributeValue(null, "vmaf"));
                        accumulator.ifPresent(window -> window.add(score));
                        if (chroma != null) {
                            chroma.add(reader.getAttributeValue(null, "psnr_cb"),
                                    reader.getAttributeValue(null, "psnr_cr"));
                        }
                        frameCount++;
                    } else if (reader.getLocalName().equals("metric")
                            && "vmaf".equals(reader.getAttributeValue(null, "name"))) {
                        if (mean != null) {
                            throw new IOException("The VMAF report contains several means");
                        }
                        mean = readScore(reader.getAttributeValue(null, "mean"));
                    }
                }
            } finally {
                reader.close();
            }
            if (frameCount == 0 || mean == null) {
                throw new IOException("The VMAF report is incomplete");
            }
            return new Report(new VmafMeasurement("vmaf", MODEL_VERSION, mean, coverage, OptionalLong.of(frameCount),
                    accumulator.map(VmafPassageAccumulator::result)),
                    chroma == null ? Optional.empty() : chroma.completeMeasurement(frameCount));
        } catch (XMLStreamException | IllegalArgumentException | ArithmeticException error) {
            throw new IOException("The VMAF report could not be read", error);
        }
    }

    private static final class ChromaMinima {
        private boolean usable = true;
        private long frames;
        private BigDecimal minimumCb = BigDecimal.valueOf(100);
        private BigDecimal minimumCr = BigDecimal.valueOf(100);

        void add(String cb, String cr) {
            if (!usable) {
                return;
            }
            try {
                minimumCb = minimumCb.min(readScore(cb));
                minimumCr = minimumCr.min(readScore(cr));
                frames++;
            } catch (IOException | IllegalArgumentException invalidChroma) {
                // The independent VMAF score remains reportable. Chroma requires both planes on every frame.
                usable = false;
            }
        }

        Optional<ChromaMeasurement> completeMeasurement(long frameCount) {
            return usable && frames == frameCount && frames > 0
                    ? Optional.of(new ChromaMeasurement(frames, minimumCb, minimumCr)) : Optional.empty();
        }
    }

    private static BigDecimal readScore(String value) throws IOException {
        if (value == null) {
            throw new IOException("A VMAF score is missing");
        }
        if (value.length() > 32) {
            throw new IOException("The VMAF score has unsupported precision");
        }
        var score = new BigDecimal(value);
        // Guard the rolling sum against unbounded scale from an exponent in an invalid report.
        if (score.scale() < -18 || score.scale() > 18) {
            throw new IOException("The VMAF score has unsupported precision");
        }
        if (score.signum() < 0 || score.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IOException("The VMAF score is outside the expected range");
        }
        return score;
    }
}
