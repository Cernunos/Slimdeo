// SPDX-License-Identifier: AGPL-3.0-only

import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegToolsProbe;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

class MeasureAnalysisReads {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Expected the media file and the destination for the JFR recording");
        }
        Path source = Path.of(args[0]).toRealPath();
        Path report = Path.of(args[1]).toAbsolutePath();
        Path state = Files.createTempDirectory("measure-preflight-");
        try {
            var files = new LocalBatchFiles();
            var converter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(),
                    new LocalConversionWorkspace(Optional.of(state)), new FfmpegToolsProbe());
            var analyzer = new AnalyzeAv1Batch(converter, files);
            var plan = new PlanAv1Batch(files).plan(new BatchRequest(List.of(source), List.of(),
                    Optional.of(state), false, "-bench"));
            var warmup = analyzer.analyze(plan, 95, AudioMode.COPY, ignored -> {}).getFirst();
            try (var recording = new Recording()) {
                recording.enable("jdk.FileRead").withThreshold(Duration.ZERO).withoutStackTrace();
                recording.start();
                long start = System.nanoTime();
                var measured = analyzer.analyze(plan, 95, AudioMode.COPY, ignored -> {}).getFirst();
                double elapsedSeconds = (System.nanoTime() - start) / 1e9;
                recording.stop();
                recording.dump(report);
                if (warmup.analysis().isEmpty() != measured.analysis().isEmpty()) {
                    throw new AssertionError("Non-reproducible verdict");
                }
                long bytesRead = bytesRead(source, report);
                System.out.printf(Locale.ROOT, "%.3f s; %,d Java bytes read from input%n", elapsedSeconds, bytesRead);
                measured.analysis().ifPresent(analysis -> System.out.printf("CRF %s, VMAF %s, MKV %s, costs %s%n",
                        analysis.crf(), analysis.sampledVmaf().toPlainString(), analysis.mkvSize(), analysis.costs()));
                measured.error().ifPresent(error -> System.out.println(error));
            }
        } finally {
            Files.delete(state);
        }
    }

    private static long bytesRead(Path source, Path report) throws Exception {
        return RecordingFile.readAllEvents(report).stream()
                .filter(event -> source.toString().equals(event.getString("path")))
                .mapToLong(event -> event.getLong("bytesRead"))
                .filter(bytes -> bytes > 0)
                .sum();
    }
}
