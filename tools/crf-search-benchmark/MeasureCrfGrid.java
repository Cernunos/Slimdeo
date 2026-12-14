// SPDX-License-Identifier: AGPL-3.0-only

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;

/** Measures an entire production recipe grid once for replay by multiple search policies. */
public class MeasureCrfGrid {
    public static void main(String[] args) throws Exception {
        var source = Path.of(args[0]);
        var work = Files.createDirectories(Path.of(args[1]));
        var encoder = new FfmpegAv1Encoder();
        var verifier = new FfmpegAv1Verifier();
        var audio = AudioMode.AUTO;
        var treatment = VideoTreatment.PRESERVE;
        long start = System.nanoTime();
        var original = verifier.prepareSource(source, work, audio, true, treatment);
        var recipe = encoder.recipe(source, work);
        double preflight = secondsSince(start);
        start = System.nanoTime();
        try (var excerpts = encoder.prepareSamples(source, original.duration(), work, treatment)) {
            double preparation = secondsSince(start);
            System.out.printf(Locale.ROOT, "# preflight=%.6f preparation=%.6f recipe=%s%n",
                    preflight, preparation, recipe.id().orElseThrow());
            String targets = Arrays.stream(QualityTarget.values())
                    .map(target -> "decision_" + target.points()).collect(Collectors.joining("\t"));
            System.out.println("crf\tsample_vmaf\tsample_seconds\tsource_bytes\tcandidate_bytes\t"
                    + "full_vmaf\tencode_seconds\tverify_seconds\t" + targets);
            for (int crf : recipe.crfSettings()) {
                var candidate = work.resolve("candidate-" + crf + ".mkv");
                start = System.nanoTime();
                var sample = excerpts.measure(crf);
                double sampleCost = secondsSince(start);
                try {
                    start = System.nanoTime();
                    encoder.encode(source, candidate, crf, audio, treatment, null);
                    double encoding = secondsSince(start);
                    start = System.nanoTime();
                    var evidence = original.verify(candidate);
                    double checking = secondsSince(start);
                    String full = evidence.measurement().map(value -> value.score().toPlainString()).orElse("");
                    String decisions = Arrays.stream(QualityTarget.values())
                            .map(target -> PublicationPolicy.assess(target, evidence).name())
                            .collect(Collectors.joining("\t"));
                    System.out.printf(Locale.ROOT, "%d\t%s\t%.6f\t%d\t%d\t%s\t%.6f\t%.6f\t%s%n",
                            crf, sample.score(), sampleCost, evidence.sourceBytes(), evidence.candidateBytes(),
                            full, encoding, checking, decisions);
                } finally {
                    Files.deleteIfExists(candidate);
                }
            }
        }
    }

    private static double secondsSince(long start) {
        return (System.nanoTime() - start) / 1e9;
    }
}
