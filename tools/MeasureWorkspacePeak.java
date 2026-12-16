// SPDX-License-Identifier: AGPL-3.0-only

import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.Av1Analysis;
import cernunos.slimdeo.application.conversion.ConversionWorkspace;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.CandidateFingerprint;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.MkvSizeEstimate;
import cernunos.slimdeo.application.conversion.StageCost;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.WorkspaceForecast;
import cernunos.slimdeo.domain.conversion.WorkspaceForecastModel;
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
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Executes one unmodified analysis and conversion while notifying the external filesystem observer. */
public final class MeasureWorkspacePeak {
    private static final BufferedReader ACK = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));

    public static void main(String[] args) throws Exception {
        if (args.length != 4) {
            throw new IllegalArgumentException("Usage: MeasureWorkspacePeak <source> <case-directory> <VMAF> <audio-mode>");
        }
        Locale.setDefault(Locale.ROOT);
        var source = Path.of(args[0]).toRealPath();
        var directory = Path.of(args[1]).toRealPath();
        var destination = directory.resolve("output.mkv");
        int target = Integer.parseInt(args[2]);
        var mode = AudioMode.valueOf(args[3]);
        var workspace = new ObservedWorkspace(new LocalConversionWorkspace(Optional.of(directory.resolve("state"))));
        var converter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(), workspace, new FfmpegToolsProbe());
        var files = new LocalBatchFiles();
        long sourceBytes = Files.size(source);
        var request = new BatchRequest(List.of(source), List.of(), Optional.of(directory), false, "-measure");
        var plan = new PlanAv1Batch(files).plan(request);
        long started = System.nanoTime();
        var estimate = new AnalyzeAv1Batch(converter, files).analyze(plan, target, mode, ignored -> { }).getFirst();
        long analysisMillis = elapsedMillis(started);
        var analysis = estimate.analysis();
        if (Files.exists(destination)) {
            throw new AssertionError("Analysis unexpectedly wrote the destination");
        }
        started = System.nanoTime();
        try {
            var result = converter.convert(source, destination, target, mode, stage -> {
                try {
                    observe("STAGE_" + stage.name());
                } catch (IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
            });
            if (result.published() && (!Files.isRegularFile(destination) || Files.size(destination) != result.candidateBytes()
                    || result.candidateBytes() >= sourceBytes || result.vmafScore().orElseThrow().doubleValue() < target)) {
                throw new AssertionError("Unexpected publication");
            }
            if (!result.published() && Files.exists(destination)) {
                throw new AssertionError("A rejected candidate was published");
            }
            record(sourceBytes, target, analysis, estimate.error(), analysisMillis, elapsedMillis(started),
                    result.rejectionCode().orElse("PUBLISHED"), result.candidateBytes(),
                    result.vmafScore().map(Object::toString).orElse(""), result.crf(),
                    result.cleanupWarning(), result.costs());
        } catch (IOException failure) {
            if (Files.exists(destination)) {
                throw new AssertionError("A failed conversion left a destination", failure);
            }
            record(sourceBytes, target, analysis, estimate.error(), analysisMillis, elapsedMillis(started),
                    clean(failure.getClass().getSimpleName() + ": " + failure.getMessage()), 0, "", 0, false, List.of());
        }
    }

    private static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    private static void record(long sourceBytes, int target, Optional<Av1Analysis> analysis,
                               Optional<IOException> error, long analysisMillis, long conversionMillis, String outcome,
                               long bytes, String vmaf, int crf, boolean cleanupWarning, List<StageCost> costs) {
        var mkv = analysis.map(Av1Analysis::mkvSize).orElse(MkvSizeEstimate.Unavailable.MEASUREMENT_UNAVAILABLE);
        long central = mkv instanceof MkvSizeEstimate.Range range ? range.estimateBytes() : 0;
        long high = mkv instanceof MkvSizeEstimate.Range range ? range.maximumBytes() : 0;
        var analysisCosts = analysis.map(Av1Analysis::costs).orElse(List.of());
        var sampled = analysis.map(result -> result.sampledVmaf().toPlainString()).orElse("");
        var analysisCrf = analysis.map(Av1Analysis::crf).orElse(0);
        var evidence = analysis.flatMap(Av1Analysis::workspaceEvidence);
        var media = evidence.map(Av1Analysis.WorkspaceEvidence::media);
        var forecast = evidence.flatMap(observation -> WorkspaceForecastModel.estimate(observation.media(), target,
                observation.preparedBytes(), observation.sampledMkvBytes(), sourceBytes, central, high));
        System.out.printf("RESULT\t%d\t%d\t%d\t%d\t%d\t%s\t%s\t%d\t%s\t%s\t%d\t%d\t%s\t%d\t%s\t%d\t%b\t%d\t%s"
                        + "\t%s\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d%n",
                sourceBytes, target, maximum(analysisCosts), central, high, mkv instanceof MkvSizeEstimate.Range ? "RANGE" : mkv,
                sampled, analysisCrf, stages(analysisCosts), error.map(failure -> clean(failure.getMessage())).orElse(""),
                analysisMillis, conversionMillis, outcome, bytes, vmaf, crf, cleanupWarning, maximum(costs), stages(costs),
                media.map(value -> value.profile().name()).orElse(""), media.map(WorkspaceForecast.Sample::frameCount).orElse(0L),
                media.map(value -> value.duration().toNanos()).orElse(0L), media.map(WorkspaceForecast.Sample::width).orElse(0),
                media.map(WorkspaceForecast.Sample::height).orElse(0),
                evidence.map(Av1Analysis.WorkspaceEvidence::preparedBytes).orElse(0L),
                evidence.map(Av1Analysis.WorkspaceEvidence::sampledMkvBytes).orElse(0L),
                forecast.map(WorkspaceForecast::workPeakBytes).orElse(0L),
                forecast.map(WorkspaceForecast::retainedOutputBytes).orElse(0L));
    }

    private static long maximum(List<StageCost> costs) {
        return costs.stream().flatMapToLong(cost -> cost.observedTemporaryBytes().stream()).max().orElse(0);
    }

    private static String stages(List<StageCost> costs) {
        return costs.stream().map(cost -> cost.step() + "=" + cost.observedTemporaryBytes().orElse(-1))
                .collect(Collectors.joining(","));
    }

    private static String clean(String value) {
        return String.valueOf(value).replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    private static void observe(String label) throws IOException {
        System.out.println("SNAP\t" + label);
        System.out.flush();
        if (!"continue".equals(ACK.readLine())) {
            throw new IOException("The external workspace observer disconnected");
        }
    }

    private record ObservedWorkspace(ConversionWorkspace delegate) implements ConversionWorkspace {
        @Override
        public Staging open(Path source, Path destination) throws IOException, InterruptedException {
            return new ObservedStaging(delegate.open(source, destination));
        }

        @Override
        public SourceStaging openAnalysis(Path source) throws IOException, InterruptedException {
            return delegate.openAnalysis(source);
        }
    }

    private record ObservedStaging(ConversionWorkspace.Staging delegate) implements ConversionWorkspace.Staging {
        @Override
        public Path directory() {
            return delegate.directory();
        }

        @Override
        public Optional<String> sourceSha256() {
            return delegate.sourceSha256();
        }

        @Override
        public OptionalLong temporaryBytes() {
            return delegate.temporaryBytes();
        }

        @Override
        public void checkSource() throws IOException, InterruptedException {
            delegate.checkSource();
        }

        @Override
        public void checkSourceIdentity() throws IOException, InterruptedException {
            delegate.checkSourceIdentity();
        }

        @Override
        public CandidateFingerprint fingerprintCandidate(Path candidate, Consumer<ReadProgress> progress)
                throws IOException, InterruptedException {
            return delegate.fingerprintCandidate(candidate, progress);
        }

        @Override
        public void publish(CandidateFingerprint candidate) throws IOException, InterruptedException {
            Path path = candidate.identity().canonicalPath();
            observe("BEFORE_LINK\t" + path);
            delegate.publish(candidate);
            observe("AFTER_LINK\t" + path);
        }

        @Override
        public void discard(Path candidate) throws IOException {
            observe("BEFORE_DISCARD");
            delegate.discard(candidate);
        }

        @Override
        public void close() throws IOException {
            try {
                observe("BEFORE_CLEANUP");
            } finally {
                delegate.close();
            }
        }
    }
}
