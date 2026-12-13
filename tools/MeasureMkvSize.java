// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.ToDoubleFunction;
import io.github.cernunos.slimdeo.application.AnalyzeAv1Batch;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.Av1Analysis;
import io.github.cernunos.slimdeo.application.Av1ConversionResult;
import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.application.MkvSizeEstimate;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;

/** Compares draft estimates and real, unmodified AV1 publications on one corpus split. */
public final class MeasureMkvSize {
    private static final String MANIFEST = "split\tfamily\tscene\tsource\tsha256\ttarget_vmaf\taudio_mode"
            + "\twidth\theight\tfps\tframes\tseed";
    private static final String RESULTS = "split\tfamily\tscene\tsha256\tsource_bytes\taudio_payload_bytes\ttarget_vmaf"
            + "\taudio_mode\tsample_vmaf\tsample_crf\tbaseline_video_bytes\trange_status\tminimum_bytes\testimate_bytes"
            + "\tmaximum_bytes\toutcome\tactual_candidate_bytes\tactual_vmaf\tactual_crf\tanalysis_ms\tconversion_ms\tanalysis_error";

    public static void main(String[] args) throws Exception {
        if (args.length < 3 || args.length > 5 || !List.of("calibration", "reserve", "edge").contains(args[1])
                || (args.length == 5 && !"aac-candidat".equals(args[4]))) {
            throw new IllegalArgumentException("Usage: MeasureMkvSize <corpus> <calibration|reserve|edge> <new-results>"
                    + " [workers] [aac-candidat]");
        }
        Locale.setDefault(Locale.ROOT);
        Path split = Path.of(args[0]).resolve(args[1]).toRealPath();
        Path output = Files.createDirectory(Path.of(args[2]).toAbsolutePath().normalize());
        int workers = args.length >= 4 ? Integer.parseInt(args[3]) : 2;
        boolean candidateAac = args.length == 5;
        var tools = MediaExecutables.installed();
        var cases = readManifest(split, args[1]);
        System.out.printf("%s · %d sources · Java %s · ffmpeg %s · ffprobe %s · %d travailleurs · AAC candidat %s%n",
                split, cases.size(), Runtime.version(), tools.ffmpeg().orElseThrow(), tools.ffprobe().orElseThrow(), workers, candidateAac);
        var measurements = new ArrayList<Measurement>();
        try (var pool = Executors.newFixedThreadPool(workers);
             var results = Files.newBufferedWriter(output.resolve("mesures.tsv"))) {
            results.write(RESULTS);
            results.newLine();
            var pending = cases.stream().map(one -> pool.submit(() -> measure(one, output, candidateAac))).toList();
            for (var future : pending) {
                var measurement = future.get();
                measurements.add(measurement);
                String row = measurement.tsv();
                results.write(row);
                results.newLine();
                results.flush();
                System.out.println(row);
            }
        }
        for (String family : measurements.stream().map(reading -> reading.fixture().family()).distinct().toList()) {
            summarize(family, measurements.stream().filter(reading -> reading.fixture().family().equals(family)).toList());
        }
    }

    private static List<Fixture> readManifest(Path split, String expected) throws IOException {
        var lines = Files.readAllLines(split.resolve("sources.tsv"));
        if (lines.size() < 2 || !lines.getFirst().equals(MANIFEST)) {
            throw new IOException("Unrecognized or empty sources.tsv");
        }
        var fixtures = new ArrayList<Fixture>();
        for (String line : lines.subList(1, lines.size())) {
            String[] fields = line.split("\t", -1);
            if (fields.length != 12 || !fields[0].equals(expected)) {
                throw new IOException("The manifest must contain only the requested split: " + line);
            }
            Path source = split.resolve(fields[3]).normalize();
            if (!split.equals(source.getParent())) {
                throw new IOException("The source must be in the requested corpus split: " + source);
            }
            fixtures.add(new Fixture(expected, fields[1], fields[2], source, fields[4], Integer.parseInt(fields[5]),
                    AudioMode.valueOf(fields[6])));
        }
        if (fixtures.stream().map(Fixture::digest).distinct().count() != fixtures.size()
                || fixtures.stream().map(Fixture::source).distinct().count() != fixtures.size()) {
            throw new IOException("Expected distinct sources within each corpus split");
        }
        return List.copyOf(fixtures);
    }

    private static Measurement measure(Fixture fixture, Path output, boolean candidateAac) throws Exception {
        requireOriginal(fixture);
        Path source = fixture.source();
        long bytes = Files.size(source);
        long audioBytes = audioPackets(fixture);
        Path destination = output.resolve(fixture.family() + "-" + fixture.scene() + ".mkv");
        var files = new LocalBatchFiles();
        var converter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(candidateAac),
                new LocalConversionWorkspace(Optional.of(output.resolve("état"))), new FfmpegToolsProbe());
        var request = new BatchRequest(List.of(source), List.of(), Optional.of(output), false, "-banc");
        var plan = new PlanAv1Batch(files).plan(request);
        long start = System.nanoTime();
        var observations = new AnalyzeAv1Batch(converter, files).analyze(plan, fixture.target(), fixture.mode(), ignored -> { });
        double analysisMs = elapsedMillis(start);
        var analysis = observations.getFirst();
        requireOriginal(fixture);
        if (Files.exists(destination)) {
            throw new AssertionError("Analysis wrote the destination for " + fixture.scene());
        }
        start = System.nanoTime();
        Optional<Av1ConversionResult> result = Optional.empty();
        String outcome;
        try {
            result = Optional.of(converter.convert(source, destination, fixture.target(), fixture.mode(), ignored -> { }));
            outcome = result.orElseThrow().rejectionCode().orElse("PUBLISHED");
        } catch (IOException failure) {
            outcome = failure.getClass().getSimpleName() + ": " + clean(failure.getMessage());
        }
        double conversionMs = elapsedMillis(start);
        requireOriginal(fixture);
        if (result.filter(Av1ConversionResult::published).isPresent()) {
            var published = result.orElseThrow();
            if (!Files.isRegularFile(destination) || Files.size(destination) != published.candidateBytes()
                    || published.candidateBytes() >= bytes || published.vmafScore().orElseThrow().doubleValue() < fixture.target()) {
                throw new AssertionError("Unexpected publication for " + fixture.scene());
            }
        } else if (Files.exists(destination)) {
            throw new AssertionError("A refused candidate is visible for " + fixture.scene());
        }
        return new Measurement(fixture, bytes, audioBytes, analysis.analysis(),
                analysis.error().map(problem -> clean(problem.getMessage())).orElse(""),
                result, outcome, analysisMs, conversionMs);
    }

    private static long audioPackets(Fixture fixture) throws Exception {
        Path ffprobe = MediaExecutables.installed().ffprobe().orElseThrow();
        Path report = Files.createTempFile("slimdeo-size-packets-", ".csv");
        try {
            var process = new ProcessBuilder(ffprobe.toString(), "-v", "error", "-select_streams", "a:0",
                    "-show_entries", "packet=size", "-of", "csv=p=0", fixture.source().toString())
                    .redirectOutput(report.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            try {
                if (!process.waitFor(20, TimeUnit.SECONDS) || process.exitValue() != 0) {
                    throw new IOException("Unable to measure the source audio packet payload: " + fixture.source());
                }
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly();
                }
            }
            try (var lines = Files.lines(report, StandardCharsets.UTF_8)) {
                return lines.filter(line -> !line.isBlank()).mapToLong(line -> Long.parseLong(line.split(",", 2)[0])).sum();
            }
        } finally {
            Files.delete(report);
        }
    }

    private static void requireOriginal(Fixture fixture) throws Exception {
        var sha256 = MessageDigest.getInstance("SHA-256");
        try (InputStream source = Files.newInputStream(fixture.source())) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = source.read(buffer)) != -1) {
                sha256.update(buffer, 0, count);
            }
        }
        if (!HexFormat.of().formatHex(sha256.digest()).equals(fixture.digest())) {
            throw new AssertionError("Unexpected source content: " + fixture.source());
        }
    }

    private static void summarize(String family, List<Measurement> readings) {
        var published = readings.stream().filter(reading -> reading.result().filter(Av1ConversionResult::published).isPresent()).toList();
        var ranged = published.stream().filter(reading -> reading.range().isPresent()).toList();
        long covered = ranged.stream().filter(Measurement::covers).count();
        long abstentions = readings.stream().filter(reading -> reading.range().isEmpty()).count();
        long falseGains = readings.stream().filter(Measurement::forecastsGain)
                .filter(reading -> reading.result().filter(result -> result.candidateBytes() >= reading.sourceBytes()).isPresent()).count();
        long refusedWithForecast = readings.stream().filter(Measurement::forecastsGain)
                .filter(reading -> !"PUBLISHED".equals(reading.outcome())).count();
        System.out.printf("%s · %d cas · %d admissibles · %d avec plage · %d couverts · %d abstentions toutes issues"
                        + " · %d refus · %d faux gains de taille observables · %d refus malgré gain prévu%n",
                family, readings.size(), published.size(), ranged.size(), covered, abstentions, readings.size() - published.size(),
                falseGains, refusedWithForecast);
        var paired = ranged.stream().filter(reading -> reading.analysis().orElseThrow().estimatedVideoBytes().isPresent()).toList();
        summarizeValues("baseline erreur absolue % sur 100", paired, reading -> Math.abs(reading.baselineError()));
        summarizeValues("centre erreur absolue % sur 100", paired, reading -> Math.abs(reading.centralError()));
        summarizeValues("biais centre % sur 100", ranged, Measurement::centralError);
        summarizeValues("largeur relative au réel % sur 100", ranged, reading -> {
            var range = reading.range().orElseThrow();
            return 100.0 * (range.maximumBytes() - range.minimumBytes()) / reading.actualBytes();
        });
        summarizeValues("analyse ms", readings, Measurement::analysisMs);
        summarizeValues("conversion ms", readings, Measurement::conversionMs);
    }

    private static void summarizeValues(String label, List<Measurement> readings, ToDoubleFunction<Measurement> value) {
        double[] sorted = readings.stream().mapToDouble(value).sorted().toArray();
        if (sorted.length == 0) {
            return;
        }
        int middle = sorted.length / 2;
        double median = sorted.length % 2 == 0 ? (sorted[middle - 1] + sorted[middle]) / 2 : sorted[middle];
        double p90 = sorted[(int) Math.ceil(0.90 * sorted.length) - 1];
        System.out.printf("  %s n=%d médiane %.3f p90 %.3f [%.3f–%.3f]%n",
                label, sorted.length, median, p90, sorted[0], sorted[sorted.length - 1]);
    }

    private static String clean(String value) {
        return value == null ? "" : value.replaceAll("[\\t\\r\\n]+", " ");
    }

    private static double elapsedMillis(long start) {
        return (System.nanoTime() - start) / 1_000_000.0;
    }

    private record Fixture(String split, String family, String scene, Path source, String digest, int target, AudioMode mode) {
    }

    private record Measurement(Fixture fixture, long sourceBytes, long audioBytes, Optional<Av1Analysis> analysis,
                               String analysisError, Optional<Av1ConversionResult> result, String outcome,
                               double analysisMs, double conversionMs) {
        Optional<MkvSizeEstimate.Range> range() {
            return analysis.map(Av1Analysis::mkvSize).filter(MkvSizeEstimate.Range.class::isInstance)
                    .map(MkvSizeEstimate.Range.class::cast);
        }

        long actualBytes() {
            return result.orElseThrow().candidateBytes();
        }

        boolean covers() {
            var limits = range().orElseThrow();
            return limits.minimumBytes() <= actualBytes() && actualBytes() <= limits.maximumBytes();
        }

        boolean forecastsGain() {
            return range().filter(limits -> limits.maximumBytes() < sourceBytes).isPresent();
        }

        double baselineError() {
            return error(analysis.orElseThrow().estimatedVideoBytes().orElseThrow());
        }

        double centralError() {
            return error(range().orElseThrow().estimateBytes());
        }

        private double error(long bytes) {
            return 100.0 * (bytes - actualBytes()) / actualBytes();
        }

        String tsv() {
            var estimate = range();
            String status = estimate.isPresent() ? "RANGE" : analysis.map(value -> value.mkvSize().toString()).orElse("ANALYSIS_ERROR");
            return String.join("\t", fixture.split(), fixture.family(), fixture.scene(), fixture.digest(), Long.toString(sourceBytes),
                    Long.toString(audioBytes), Integer.toString(fixture.target()), fixture.mode().name(),
                    analysis.map(value -> value.sampledVmaf().toPlainString()).orElse(""),
                    analysis.map(value -> Integer.toString(value.crf())).orElse(""),
                    analysis.filter(value -> value.estimatedVideoBytes().isPresent())
                            .map(value -> Long.toString(value.estimatedVideoBytes().orElseThrow())).orElse(""),
                    status, estimate.map(value -> Long.toString(value.minimumBytes())).orElse(""),
                    estimate.map(value -> Long.toString(value.estimateBytes())).orElse(""),
                    estimate.map(value -> Long.toString(value.maximumBytes())).orElse(""), outcome,
                    result.map(value -> Long.toString(value.candidateBytes())).orElse(""),
                    result.flatMap(Av1ConversionResult::vmafScore).map(value -> value.toPlainString()).orElse(""),
                    result.map(value -> Integer.toString(value.crf())).orElse(""),
                    "%.3f".formatted(analysisMs), "%.3f".formatted(conversionMs), analysisError);
        }
    }
}
