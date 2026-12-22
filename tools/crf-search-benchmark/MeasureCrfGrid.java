// SPDX-License-Identifier: AGPL-3.0-only

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import cernunos.slimdeo.application.conversion.Av1Encoder.PreparedSamples;
import cernunos.slimdeo.application.conversion.Av1Verifier.PreparedSource;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;

/** Measures an entire production recipe grid once for replay by multiple search policies. */
public class MeasureCrfGrid {
    public static void main(String[] args) throws Exception {
        if (args.length != 2 && (args.length < 4 || !"--full-only".equals(args[2]))) {
            throw new IllegalArgumentException("Expected source, work directory and optionally --full-only CRF...");
        }
        var source = Path.of(args[0]).toAbsolutePath();
        var work = Path.of(args[1]).toAbsolutePath();
        List<Integer> explicit = Arrays.stream(args).skip(3).map(Integer::parseInt).distinct().toList();
        if (explicit.stream().anyMatch(crf -> crf < 1 || crf > 63)) {
            throw new IllegalArgumentException("CRFs must be between 1 and 63");
        }
        if (explicit.isEmpty()) {
            Files.createDirectories(work);
        } else {
            Files.createDirectory(work);
        }
        if (explicit.isEmpty()) {
            runGrid(source, work, explicit);
            return;
        }
        var files = new LocalBatchFiles();
        String before = files.sha256(source, progress -> { });
        try {
            runGrid(source, work, explicit);
        } finally {
            if (!before.equals(files.sha256(source, progress -> { }))) {
                throw new IllegalStateException("The input changed during the full-file grid");
            }
            System.out.println("# original_unchanged=true");
        }
    }

    private static void runGrid(Path source, Path work, List<Integer> explicit) throws Exception {
        var encoder = new FfmpegAv1Encoder();
        var verifier = new FfmpegAv1Verifier();
        var audio = AudioMode.AUTO;
        var treatment = VideoTreatment.PRESERVE;
        long start = System.nanoTime();
        var original = verifier.prepareSource(source, work, audio, true, treatment);
        var recipe = encoder.recipe(source, work);
        double preflight = secondsSince(start);
        if (!explicit.isEmpty()) {
            reportHeader(preflight, 0, recipe.id().orElseThrow());
            measureGrid(source, work, encoder, original, explicit, null);
            return;
        }
        start = System.nanoTime();
        try (var excerpts = encoder.prepareSamples(source, original.duration(), work, treatment)) {
            reportHeader(preflight, secondsSince(start), recipe.id().orElseThrow());
            measureGrid(source, work, encoder, original, recipe.crfSettings(), excerpts);
        }
    }

    private static void reportHeader(double preflight, double preparation, String recipe) {
        System.out.printf(Locale.ROOT, "# preflight=%.6f preparation=%.6f recipe=%s%n", preflight, preparation, recipe);
        String targets = Arrays.stream(QualityTarget.values())
                .map(target -> "decision_" + target.points()).collect(Collectors.joining("\t"));
        System.out.println("crf\tsample_vmaf\tsample_seconds\tsource_bytes\tcandidate_bytes\t"
                + "full_vmaf\tencode_seconds\tverify_seconds\t" + targets);
    }

    private static void measureGrid(Path source, Path work, FfmpegAv1Encoder encoder, PreparedSource original,
                                    List<Integer> settings, PreparedSamples excerpts) throws Exception {
        for (int crf : settings) {
            var candidate = work.resolve("candidate-" + crf + ".mkv");
            long start = System.nanoTime();
            var sample = excerpts == null ? null : excerpts.measure(crf);
            String sampleCost = sample == null ? "" : String.format(Locale.ROOT, "%.6f", secondsSince(start));
            try {
                start = System.nanoTime();
                encoder.encode(source, candidate, crf, AudioMode.AUTO, VideoTreatment.PRESERVE, null);
                double encoding = secondsSince(start);
                start = System.nanoTime();
                var evidence = original.verify(candidate);
                double checking = secondsSince(start);
                String full = evidence.measurement().map(value -> value.score().toPlainString()).orElse("");
                String decisions = Arrays.stream(QualityTarget.values())
                        .map(target -> PublicationPolicy.assess(target, evidence).name())
                        .collect(Collectors.joining("\t"));
                System.out.printf(Locale.ROOT, "%d\t%s\t%s\t%d\t%d\t%s\t%.6f\t%.6f\t%s%n",
                        crf, sample == null ? "" : sample.score(), sampleCost, evidence.sourceBytes(),
                        evidence.candidateBytes(), full, encoding, checking, decisions);
            } finally {
                Files.deleteIfExists(candidate);
            }
        }
    }

    private static double secondsSince(long start) {
        return (System.nanoTime() - start) / 1e9;
    }
}
