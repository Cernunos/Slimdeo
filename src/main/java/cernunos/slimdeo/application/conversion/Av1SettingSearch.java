// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Consumer;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.SourceStaging;
import cernunos.slimdeo.application.conversion.ConvertAv1.Observer;
import cernunos.slimdeo.application.conversion.EncodingAttempt.Outcome;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

/** Searches the recipe's CRFs on the same extracted references and records each attempt. */
final class Av1SettingSearch {
    private final Av1Encoder encoder;

    Av1SettingSearch(Av1Encoder encoder) {
        this.encoder = encoder;
    }

    Selection choose(Path source, Duration duration, SourceStaging staging, QualityTarget target,
                                    Observer observer, Av1Encoder.Recipe recipe, VideoTreatment treatment, SamplingMode mode,
                                    Consumer<ConvertAv1.Progress> progress, Consumer<CrfSearchTrace.Attempt> trace)
            throws IOException, InterruptedException {
        int attemptNumber = 0;
        long firstStarted = System.nanoTime();
        var settings = recipe.crfSettings();
        try (var prepared = prepareSamples(source, duration, staging, observer, firstStarted, recipe, treatment, mode)) {
            for (int index = 0; index < settings.size(); index++) {
                if (Thread.interrupted()) {
                    throw new InterruptedException("Conversion cancelled");
                }
                int crf = settings.get(index);
                var attempt = new AttemptProgress(++attemptNumber, settings.size(), progress);
                progress.accept(attempt.snapshot(ConversionStage.SAMPLING));
                long start = index == 0 ? firstStarted : System.nanoTime();
                Av1Encoder.Sample sample;
                try {
                    staging.checkSourceIdentity();
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedException("Conversion cancelled");
                    }
                    sample = attempt.during(ConversionStage.SAMPLING, () -> prepared.measure(crf));
                } catch (IOException | InterruptedException failure) {
                    observeFailure(observer, Coverage.EXCERPTS, crf, recipe, start, "SAMPLING_ERROR", failure);
                    throw failure;
                }
                boolean passes = sample.score().compareTo(target.minimumScore()) >= 0;
                observer.attempted(new EncodingAttempt(Coverage.EXCERPTS, crf, recipe.preset(), elapsedSince(start),
                        passes ? Outcome.PASSED : Outcome.REJECTED,
                        passes ? Optional.empty() : Optional.of(PublicationDecision.BELOW_QUALITY_TARGET.name()),
                        Optional.of(sample.score()), sample.measurement(), OptionalLong.empty(), OptionalLong.empty(),
                        Map.of(), recipe.id()));
                boolean selected = passes || index == settings.size() - 1;
                OptionalInt next = selected ? OptionalInt.empty() : OptionalInt.of(settings.get(index + 1));
                trace.accept(sampleTrace(crf, sample, passes, next, start));
                if (selected) {
                    return new Selection(index, sample, mode.analysis() ? staging.temporaryBytes() : OptionalLong.empty());
                }
            }
            throw new IllegalStateException("The CRF search must contain at least one setting");
        }
    }

    private static CrfSearchTrace.Attempt sampleTrace(int crf, Av1Encoder.Sample sample,
                                                     boolean passes, OptionalInt next, long start) {
        return new CrfSearchTrace.Attempt(CrfSearchTrace.Phase.EXCERPTS, crf, Optional.of(sample.score()),
                OptionalLong.empty(), passes ? CrfSearchTrace.Outcome.MET : CrfSearchTrace.Outcome.MISSED,
                CrfSearchTrace.Outcome.UNKNOWN, next, next.isPresent() ? CrfSearchTrace.Reason.SAMPLE_BELOW_TARGET
                        : CrfSearchTrace.Reason.SAMPLE_SEED, OptionalLong.of(elapsedSince(start).toMillis()));
    }

    private Av1Encoder.PreparedSamples prepareSamples(Path source, Duration duration, SourceStaging staging,
                                                       Observer observer, long started, Av1Encoder.Recipe recipe,
                                                       VideoTreatment treatment, SamplingMode mode)
            throws IOException, InterruptedException {
        if (mode == SamplingMode.DIRECT && treatment.lut().isEmpty()) {
            return crf -> encoder.sample(source, duration, staging.directory(), crf);
        }
        try {
            staging.checkSourceIdentity();
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedException("Conversion cancelled");
                    }
            return mode == SamplingMode.BOUNDED_ANALYSIS
                    ? encoder.prepareBoundedSamples(source, duration, staging.directory(), treatment)
                    : encoder.prepareSamples(source, duration, staging.directory(), treatment);
        } catch (IOException | InterruptedException failure) {
            observeFailure(observer, Coverage.EXCERPTS, recipe.crfSettings().getFirst(), recipe, started,
                    "SAMPLING_ERROR", failure);
            throw failure;
        }
    }

    record Selection(int index, Av1Encoder.Sample sample, OptionalLong preparedBytes) {
    }

    enum SamplingMode {
        DIRECT, PREPARED, ANALYSIS, BOUNDED_ANALYSIS;

        boolean analysis() {
            return this == ANALYSIS || this == BOUNDED_ANALYSIS;
        }
    }

    static void observeFailure(Observer observer, Coverage scope, int crf, Av1Encoder.Recipe recipe, long start,
                                       String failureCode, Exception failure) throws IOException {
        // A pending interrupt can close file channels during journal writes.
        boolean interruptFlag = Thread.interrupted();
        try {
            boolean cancelled = interruptFlag || failure instanceof InterruptedException;
            var outcome = cancelled ? Outcome.INTERRUPTED : Outcome.FAILED;
            observer.attempted(new EncodingAttempt(scope, crf, recipe.preset(), elapsedSince(start), outcome,
                    Optional.of(cancelled ? "INTERRUPTED" : failureCode), Optional.empty(), Optional.empty(),
                    OptionalLong.empty(), OptionalLong.empty(), Map.of(), recipe.id()));
        } catch (IOException journalFailure) {
            journalFailure.addSuppressed(failure);
            throw journalFailure;
        } finally {
            if (interruptFlag) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static Duration elapsedSince(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }
}
