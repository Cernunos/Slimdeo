// SPDX-License-Identifier: AGPL-3.0-only

import io.github.cernunos.slimdeo.application.AnalyzeAv1Batch;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegToolsProbe;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Times one warmed analysis with the application version present on the class path. */
class MeasureMkvAnalysisTime {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: MeasureMkvAnalysisTime <source> <audio-mode>");
        }
        Path source = Path.of(args[0]).toRealPath();
        AudioMode audio = AudioMode.valueOf(args[1]);
        Path state = Files.createTempDirectory("slimdeo-mesure-temps-");
        try {
            var files = new LocalBatchFiles();
            var converter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(),
                    new LocalConversionWorkspace(Optional.of(state)), new FfmpegToolsProbe());
            var plan = new PlanAv1Batch(files).plan(new BatchRequest(List.of(source), List.of(), Optional.of(state),
                    false, "-temps"));
            var analyzer = new AnalyzeAv1Batch(converter, files);
            var warmup = analyzer.analyze(plan, 95, audio, ignored -> { }).getFirst().analysis().orElseThrow();
            long start = System.nanoTime();
            var measured = analyzer.analyze(plan, 95, audio, ignored -> { }).getFirst().analysis().orElseThrow();
            double elapsed = (System.nanoTime() - start) / 1_000_000.0;
            if (warmup.crf() != measured.crf() || warmup.sampledVmaf().compareTo(measured.sampledVmaf()) != 0
                    || !warmup.estimatedVideoBytes().equals(measured.estimatedVideoBytes())) {
                throw new AssertionError("The warmed and measured analyses used different settings or observations");
            }
            System.out.printf(Locale.ROOT, "%.3f\t%d\t%s\t%d%n", elapsed, measured.crf(), measured.sampledVmaf(),
                    measured.estimatedVideoBytes().orElseThrow());
        } finally {
            List<Path> paths;
            try (var files = Files.walk(state)) {
                paths = files.sorted(Comparator.reverseOrder()).toList();
            }
            for (Path path : paths) {
                Files.delete(path);
            }
        }
    }
}
