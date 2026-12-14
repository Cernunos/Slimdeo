// SPDX-License-Identifier: AGPL-3.0-only

import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.Av1Analysis;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.StageCost;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegToolsProbe;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Repeatedly runs the normal Analyze action in the same warmed JVM. */
class MeasureBoundedAnalysis {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("Expected a source, an audio mode and an empty working directory");
        }
        Path source = Path.of(args[0]).toRealPath();
        AudioMode audio = AudioMode.valueOf(args[1]);
        Path state = Files.createDirectory(Path.of(args[2]).toAbsolutePath());
        var files = new LocalBatchFiles();
        var converter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(),
                new LocalConversionWorkspace(Optional.of(state)), new FfmpegToolsProbe());
        var analyzer = new AnalyzeAv1Batch(converter, files);
        var plan = new PlanAv1Batch(files).plan(new BatchRequest(List.of(source), List.of(),
                Optional.of(state), false, "-bench"));
        try (var commands = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            System.out.println("ready");
            for (String command; (command = commands.readLine()) != null; ) {
                if (command.equals("quit")) {
                    break;
                }
                Optional<Path> jfr = command.equals("measure") ? Optional.empty() : Optional.of(Path.of(command));
                try (var recording = recording(jfr)) {
                    long start = System.nanoTime();
                    var estimates = analyzer.analyze(plan, 95, audio, ignored -> { });
                    double elapsed = (System.nanoTime() - start) / 1e6;
                    long javaBytes = jfr.isPresent() ? finishRecording(recording, source, jfr.orElseThrow()) : -1;
                    var estimate = estimates.stream().findFirst();
                    print(estimate.flatMap(AnalyzeAv1Batch.Estimate::analysis),
                            estimate.flatMap(AnalyzeAv1Batch.Estimate::error), elapsed, javaBytes);
                }
            }
        } finally {
            Files.delete(state);
        }
    }

    private static Recording recording(Optional<Path> jfr) {
        if (jfr.isEmpty()) {
            return null;
        }
        var recording = new Recording();
        recording.enable("jdk.FileRead").withThreshold(Duration.ZERO).withoutStackTrace();
        recording.start();
        return recording;
    }

    private static long finishRecording(Recording recording, Path source, Path report) throws Exception {
        recording.stop();
        recording.dump(report);
        return RecordingFile.readAllEvents(report).stream()
                .filter(event -> source.toString().equals(event.getString("path")))
                .mapToLong(event -> event.getLong("bytesRead")).filter(bytes -> bytes > 0).sum();
    }

    private static void print(Optional<Av1Analysis> analysis, Optional<IOException> error,
                              double elapsed, long javaBytes) throws ReflectiveOperationException {
        var value = analysis.orElse(null);
        var costs = value == null ? failureCosts(error.orElse(null)) : value.costs();
        var fields = new ArrayList<>(List.of(
                String.format(Locale.ROOT, "%.3f", elapsed),
                value == null ? error.map(MeasureBoundedAnalysis::reason).orElse("not_analyzable")
                        : value.reachesSampleTarget() ? "target_met" : "below_target",
                value == null ? "na" : Integer.toString(value.crf()),
                value == null ? "na" : value.sampledVmaf().toPlainString(),
                value == null ? "na" : value.mkvSize().toString(),
                value == null ? "na" : bounded(value),
                javaBytes < 0 ? "na" : Long.toString(javaBytes)));
        for (var stage : List.of(ConversionStage.VALIDATING, ConversionStage.SAMPLING)) {
            var cost = costs.stream().filter(entry -> entry.step() == stage).findFirst();
            fields.add(cost.map(entry -> String.format(Locale.ROOT, "%.3f", entry.elapsed().toNanos() / 1e6)).orElse("na"));
            fields.add(cost.filter(entry -> entry.observedTemporaryBytes().isPresent())
                    .map(entry -> Long.toString(entry.observedTemporaryBytes().orElseThrow())).orElse("na"));
        }
        System.out.println(String.join("\t", fields));
    }

    // The same harness runs against main, where these accessors are not yet present.
    private static String bounded(Av1Analysis value) throws ReflectiveOperationException {
        try {
            return value.getClass().getMethod("boundedPreflight").invoke(value).toString();
        } catch (NoSuchMethodException ignored) {
            return "false";
        }
    }

    private static List<StageCost> failureCosts(IOException failure) throws ReflectiveOperationException {
        if (failure != null && failure.getClass().getSimpleName().equals("AnalysisBudgetExceededException")) {
            Object costs = failure.getClass().getMethod("costs").invoke(failure);
            if (costs instanceof List<?> list) {
                return list.stream().map(StageCost.class::cast).toList();
            }
        }
        return List.of();
    }

    private static String reason(IOException failure) {
        return switch (failure) {
            case ConversionFailure conversion -> conversion.issueCode();
            case ConversionPreflightException preflight -> preflight.reason().name();
            case UnsupportedSourceException unsupported -> unsupported.reason().name();
            default -> failure.getClass().getSimpleName();
        };
    }
}
