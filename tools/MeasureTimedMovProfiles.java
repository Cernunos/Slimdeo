// SPDX-License-Identifier: AGPL-3.0-only

import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegToolsProbe;
import cernunos.slimdeo.infrastructure.ffprobe.FfprobeDiscovery;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Replays ordinary draft analysis and verified publication on a separate synthetic corpus. */
class MeasureTimedMovProfiles {
    private static final int TARGET = 95;
    private static final AudioMode AUDIO = AudioMode.AUTO;

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) {
            throw new IllegalArgumentException("Expected a corpus directory, a new output directory and optionally .mov or .mp4");
        }
        String extension = args.length == 3 ? args[2] : ".mov";
        if (!List.of(".mov", ".mp4").contains(extension)) {
            throw new IllegalArgumentException("Expected .mov or .mp4 as the corpus extension");
        }
        Path corpus = Path.of(args[0]).toRealPath();
        Path output = Files.createDirectory(Path.of(args[1]).toAbsolutePath());
        var files = new LocalBatchFiles();
        var verifier = new FfmpegAv1Verifier();
        var workspace = new LocalConversionWorkspace(Optional.of(output));
        var converter = new ConvertAv1(new FfmpegAv1Encoder(), verifier, workspace, new FfmpegToolsProbe());
        var probe = new FfprobeDiscovery();
        var planner = new PlanAv1Batch(files, probe);
        var analyzer = new AnalyzeAv1Batch(converter, files);
        var protectedDestination = Files.writeString(output.resolve("occupied.mkv"), "Existing destination");
        var occupiedHash = sha256(protectedDestination);
        System.out.println("file\tdiscovery\tdiscovery_ms\tpreflight\tpreflight_ms\tanalysis\tanalysis_ms\tvmaf_sample"
                + "\tconversion\tconversion_ms\tsource_bytes\tcandidate_bytes\tvmaf_full\toutput_audio\tsource_sha256"
                + "\toutput_sha256\toccupied_sha256");
        List<Path> sources;
        try (var entries = Files.list(corpus)) {
            sources = entries.filter(path -> path.getFileName().toString().endsWith(extension)).sorted().toList();
        }
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("The selected corpus has no " + extension + " fixtures");
        }
        for (Path source : sources) {
            String originalHash = sha256(source);
            long sourceBytes = Files.size(source);
            long discoveryStart = System.nanoTime();
            var discovery = probe.probe(source);
            double discoveryMillis = millisSince(discoveryStart);
            var request = new BatchRequest(List.of(source), List.of(), Optional.of(output), false, "-qualified");
            var plan = planner.plan(request);
            if (plan.entries().size() != 1 || !plan.entries().getFirst().ready()) {
                throw new IllegalStateException("Could not prepare the fixture in the ordinary draft: " + source.getFileName());
            }
            String preflight = "PASS";
            Path inspection = Files.createTempDirectory(output, "preflight-");
            long preflightStart = System.nanoTime();
            try {
                verifier.validateSource(source, inspection, AUDIO);
            } catch (IOException refusal) {
                preflight = issue(refusal);
            }
            double preflightMillis = millisSince(preflightStart);
            try (var reports = Files.list(inspection)) {
                for (Path report : reports.toList()) {
                    Files.delete(report);
                }
            }
            Files.delete(inspection);
            long analysisStart = System.nanoTime();
            var estimate = analyzer.analyze(plan, TARGET, AUDIO, ignored -> {}).getFirst();
            double analysisMillis = millisSince(analysisStart);
            String analysis = estimate.analysis().map(value -> value.reachesSampleTarget() ? "AT_TARGET" : "BELOW_TARGET")
                    .orElseGet(() -> issue(estimate.error().orElseThrow()));
            String sampleScore = estimate.analysis().map(value -> value.sampledVmaf().toPlainString()).orElse("");
            Path destination = plan.entries().getFirst().destination().orElseThrow();
            long conversionStart = System.nanoTime();
            var conversion = convert(converter, source, destination, sourceBytes);
            double conversionMillis = millisSince(conversionStart);
            checkOccupied(converter, source, protectedDestination);
            if (!originalHash.equals(sha256(source)) || !occupiedHash.equals(sha256(protectedDestination))) {
                throw new AssertionError("A protected file changed: " + source.getFileName());
            }
            System.out.printf(Locale.ROOT, "%s\t%s\t%.3f\t%s\t%.3f\t%s\t%.3f\t%s\t%s\t%.3f\t%d\t%s\t%s\t%s\t%s\t%s\t%s%n",
                    source.getFileName(), discovery.result(), discoveryMillis, preflight, preflightMillis,
                    analysis, analysisMillis, sampleScore, conversion.status(), conversionMillis, sourceBytes,
                    conversion.candidateBytes(), conversion.fullScore(), conversion.outputAudio(), originalHash,
                    Files.exists(destination) ? sha256(destination) : "", occupiedHash);
        }
    }

    private static Outcome convert(ConvertAv1 converter, Path source, Path destination, long sourceBytes)
            throws IOException, InterruptedException {
        try {
            var result = converter.convert(source, destination, TARGET, AUDIO, ignored -> {});
            requireConsistentPublication(result, destination, sourceBytes);
            return new Outcome(result.rejectionCode().orElse("PUBLISHED"), Long.toString(result.candidateBytes()),
                    result.vmafScore().map(BigDecimal::toPlainString).orElse(""), result.outputAudioCodec().orElse(""));
        } catch (IOException refusal) {
            if (Files.exists(destination)) {
                throw new AssertionError("An unsuccessful attempt left a destination file", refusal);
            }
            return new Outcome(issue(refusal), "", "", "");
        }
    }

    private static void requireConsistentPublication(Av1ConversionResult result, Path destination, long sourceBytes)
            throws IOException {
        if (result.published() != Files.exists(destination)) {
            throw new AssertionError("The reported outcome and output presence disagree");
        }
        if (result.published() && (result.sourceBytes() != sourceBytes || result.candidateBytes() != Files.size(destination)
                || result.candidateBytes() >= sourceBytes
                || result.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(TARGET)) < 0)) {
            throw new AssertionError("Publication without a strict size gain and an integral VMAF score at target");
        }
    }

    private static void checkOccupied(ConvertAv1 converter, Path source, Path occupied)
            throws IOException, InterruptedException {
        try {
            converter.convert(source, occupied, TARGET, AUDIO, ignored -> {});
        } catch (FileAlreadyExistsException expected) {
            return;
        }
        throw new AssertionError("An occupied destination was not refused");
    }

    private static String issue(IOException failure) {
        return switch (failure) {
            case UnsupportedSourceException unsupported -> unsupported.issueCode();
            case ConversionPreflightException preflight -> preflight.reason().name();
            case ConversionFailure conversion -> conversion.issueCode();
            default -> failure.getClass().getSimpleName();
        };
    }

    private static String sha256(Path file) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        try (var reader = new DigestInputStream(Files.newInputStream(file), digest)) {
            reader.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static double millisSince(long start) {
        return (System.nanoTime() - start) / 1e6;
    }

    private record Outcome(String status, String candidateBytes, String fullScore, String outputAudio) { }
}
