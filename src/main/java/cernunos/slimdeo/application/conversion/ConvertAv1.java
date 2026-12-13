// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.SourceStaging;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.Staging;
import cernunos.slimdeo.application.conversion.EncodingAttempt.Outcome;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

/** Tunes an AV1 conversion and publishes it only after the full candidate passes verification. */
public final class ConvertAv1 {
    public record Progress(ConversionStage step, OptionalDouble fraction, OptionalInt attempt) {
        static Progress stage(ConversionStage step) {
            return new Progress(step, OptionalDouble.empty(), OptionalInt.empty());
        }

        static Progress attempt(ConversionStage step, int number) {
            return new Progress(step, OptionalDouble.empty(), OptionalInt.of(number));
        }
    }

    public interface Observer {
        default void sourceIdentified(Optional<String> sourceSha256) throws IOException, InterruptedException {
        }

        default void attempted(EncodingAttempt attempt) throws IOException {
        }

        /** Records the verified candidate before the destination is created. */
        default void beforePublication(Staging staging, Path candidate, Av1ConversionResult verifiedResult)
                throws IOException, InterruptedException {
        }
    }

    private static final Observer NO_OBSERVER = new Observer() { };
    private static final QualityTarget DEFAULT_TARGET = QualityTarget.VMAF_95;

    private final Av1Encoder encoder;
    private final Av1Verifier verifier;
    private final ConversionWorkspace workspace;
    private final EncodingToolsProbe tools;

    public ConvertAv1(Av1Encoder encoder, Av1Verifier verifier, ConversionWorkspace workspace, EncodingToolsProbe tools) {
        this.encoder = encoder;
        this.verifier = verifier;
        this.workspace = workspace;
        this.tools = tools;
    }

    public List<Integer> supportedTargets() {
        return Arrays.stream(QualityTarget.values()).map(QualityTarget::points).toList();
    }

    public void recoverWorkspace() throws IOException, InterruptedException {
        workspace.recover();
    }

    public Av1ConversionResult convert(Path source, Path destination, Consumer<ConversionStage> progress)
            throws IOException, InterruptedException {
        return convert(source, destination, DEFAULT_TARGET.points(), progress);
    }

    public Av1ConversionResult convert(Path source, Path destination, int targetVmaf, Consumer<ConversionStage> progress)
            throws IOException, InterruptedException {
        return convert(source, destination, targetVmaf, AudioMode.COPY, progress);
    }

    public Av1ConversionResult convert(Path source, Path destination, int targetVmaf, AudioMode audioMode,
                                        Consumer<ConversionStage> progress) throws IOException, InterruptedException {
        return convert(source, destination, targetVmaf, audioMode, VideoTreatment.PRESERVE, progress);
    }

    public Av1ConversionResult convert(Path source, Path destination, int targetVmaf, AudioMode audioMode,
                                       VideoTreatment treatment, Consumer<ConversionStage> progress)
            throws IOException, InterruptedException {
        return convert(source, destination, targetVmaf, audioMode, treatment, stagesOnly(progress), null, NO_OBSERVER, true);
    }

    Av1ConversionResult convertAfterToolCheck(Path source, Path destination, int targetVmaf, Consumer<ConversionStage> progress)
            throws IOException, InterruptedException {
        return convertAfterToolCheck(source, destination, targetVmaf, progress, NO_OBSERVER);
    }

    Av1ConversionResult convertAfterToolCheck(Path source, Path destination, int targetVmaf, Consumer<ConversionStage> progress,
                                             Observer observer) throws IOException, InterruptedException {
        return convertAfterToolCheck(source, destination, targetVmaf, AudioMode.COPY, progress, observer);
    }

    Av1ConversionResult convertAfterToolCheck(Path source, Path destination, int targetVmaf, AudioMode audioMode,
                                              Consumer<ConversionStage> progress, Observer observer)
            throws IOException, InterruptedException {
        return convertAfterToolCheck(source, destination, targetVmaf, audioMode, stagesOnly(progress), observer, null);
    }

    Av1ConversionResult convertAfterToolCheck(Path source, Path destination, int targetVmaf, AudioMode audioMode,
                                              Consumer<Progress> progress, Observer observer, EncodingToolStatus status)
            throws IOException, InterruptedException {
        return convertAfterToolCheck(source, destination, targetVmaf, audioMode, VideoTreatment.PRESERVE,
                progress, observer, status);
    }

    public Av1ConversionResult convertAfterToolCheck(Path source, Path destination, int targetVmaf, AudioMode audioMode,
                                                    VideoTreatment treatment, Consumer<Progress> progress,
                                             Observer observer, EncodingToolStatus status)
            throws IOException, InterruptedException {
        return convert(source, destination, targetVmaf, audioMode, treatment, progress, status, observer, false);
    }

    private Av1ConversionResult convert(Path source, Path destination, int targetVmaf, AudioMode audioMode,
                                        VideoTreatment treatment, Consumer<Progress> progress,
                                        EncodingToolStatus status, Observer observer,
                                        boolean checkTools)
            throws IOException, InterruptedException {
        QualityTarget target = QualityTarget.forPoints(targetVmaf);
        Path input = source.toAbsolutePath();
        Path output = destination.toAbsolutePath();
        if (output.getFileName() == null || !output.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mkv")) {
            throw new ConversionPreflightException(Reason.INVALID_DESTINATION);
        }

        report(progress, Progress.stage(ConversionStage.VALIDATING));
        Av1ConversionResult result = null;
        try (var costs = new StageCosts()) {
            costs.begin(ConversionStage.VALIDATING);
            EncodingToolStatus activeTools = checkTools ? validateTools() : status;
            checkCancelled();
            try (Staging staging = workspace.open(input, output)) {
                costs.attach(staging);
                observer.sourceIdentified(staging.sourceSha256());
                boolean reuse = canReuse(staging, activeTools);
                var inspected = verifier.prepareSource(input, staging.directory(), audioMode, reuse, treatment);
                var recipe = new MediaRecipe(audioMode, treatment, encoder.recipe(input, staging.directory()));
                reportStage(progress, costs, Progress.stage(ConversionStage.SAMPLING));
                Selection selection = chooseSetting(input, inspected.duration(), staging, target, observer, reuse, recipe, false);
                result = convertAndVerify(input, output, staging, selection.index(), target, recipe, progress,
                        observer, inspected, costs);
                costs.finish();
                result = result.withCosts(costs.completed());
            }
        } catch (IOException failure) {
            // A cleanup error after a completed attempt does not undo an already published file.
            if (result != null) {
                return result.withCleanupWarning();
            }
            if (failure instanceof InterruptedIOException && Thread.interrupted()) {
                var cancellation = new InterruptedException("Conversion cancelled");
                cancellation.initCause(failure);
                throw cancellation;
            }
            throw ConversionFailure.inDestinationWorkspace(failure);
        }
        return result;
    }

    public Av1Analysis analyze(Path source, long sourceBytes, int targetVmaf, AudioMode audioMode, EncodingToolStatus status)
            throws IOException, InterruptedException {
        return analyze(source, sourceBytes, targetVmaf, audioMode, VideoTreatment.PRESERVE, status);
    }

    public Av1Analysis analyze(Path source, long sourceBytes, int targetVmaf, AudioMode audioMode, VideoTreatment treatment,
                        EncodingToolStatus status) throws IOException, InterruptedException {
        QualityTarget target = QualityTarget.forPoints(targetVmaf);
        try (var costs = new StageCosts()) {
            costs.begin(ConversionStage.VALIDATING);
            try (SourceStaging staging = workspace.openAnalysis(source)) {
                costs.attach(staging);
                var inspected = verifier.prepareAnalysis(source, staging.directory(), audioMode, treatment);
                var recipe = new MediaRecipe(audioMode, treatment, encoder.recipe(source, staging.directory()));
                costs.begin(ConversionStage.SAMPLING);
                Selection selection = chooseSetting(source, inspected.duration(), staging, target, NO_OBSERVER,
                        true, recipe, true); // The references belong to this analysis workspace.
                var sample = selection.sample();
                boolean reachesTarget = sample.score().compareTo(target.minimumScore()) >= 0;
                MkvSizeEstimate mkv = reachesTarget ? inspected.estimateMkvSize(sample)
                        : MkvSizeEstimate.Unavailable.SAMPLE_BELOW_TARGET;
                staging.checkSource();
                costs.finish();
                return Av1Analysis.fromSample(recipe.encoding().crfSettings().get(selection.index()), sample, sourceBytes, reachesTarget,
                        costs.completed(), mkv, inspected, selection.preparedBytes());
            }
        } catch (InterruptedIOException failure) {
            if (Thread.interrupted()) {
                var cancellation = new InterruptedException("Analysis cancelled");
                cancellation.initCause(failure);
                throw cancellation;
            }
            throw failure;
        }
    }

    private static boolean canReuse(SourceStaging staging, EncodingToolStatus status) {
        return staging.sourceSha256().isPresent() && status != null
                && status.ffmpegVersion().isPresent() && status.ffprobeVersion().isPresent();
    }

    public EncodingToolStatus validateTools() throws ConversionPreflightException, InterruptedException {
        EncodingToolStatus status;
        try {
            status = tools.inspect();
        } catch (IOException failure) {
            throw new ConversionPreflightException(Reason.TOOL_CHECK_FAILED, failure);
        }
        if (!status.ffmpegAvailable()) {
            throw new ConversionPreflightException(Reason.FFMPEG_MISSING);
        }
        if (status.ffprobeVersion().isEmpty()) {
            throw new ConversionPreflightException(Reason.FFPROBE_MISSING);
        }
        if (!status.svtAv1()) {
            throw new ConversionPreflightException(Reason.SVT_AV1_MISSING);
        }
        if (!status.vmaf()) {
            throw new ConversionPreflightException(Reason.VMAF_MISSING);
        }
        return status;
    }

    private Selection chooseSetting(Path source, Duration duration, SourceStaging staging, QualityTarget target,
                                    Observer observer, boolean prepareReferences, MediaRecipe recipe, boolean measurePreparation)
            throws IOException, InterruptedException {
        long firstStarted = System.nanoTime();
        var settings = recipe.encoding().crfSettings();
        try (var prepared = prepareSamples(source, duration, staging, observer, prepareReferences, firstStarted, recipe)) {
            for (int index = 0; index < settings.size(); index++) {
                checkCancelled();
                int crf = settings.get(index);
                long start = index == 0 ? firstStarted : System.nanoTime();
                Av1Encoder.Sample sample;
                try {
                    staging.checkSourceIdentity();
                    sample = prepared.measure(crf);
                } catch (IOException | InterruptedException failure) {
                    observeFailure(observer, Coverage.EXCERPTS, crf, recipe.encoding(), start, "SAMPLING_ERROR", failure);
                    throw failure;
                }
                boolean passes = sample.score().compareTo(target.minimumScore()) >= 0;
                observer.attempted(new EncodingAttempt(Coverage.EXCERPTS, crf, recipe.encoding().preset(), elapsedSince(start),
                        passes ? Outcome.PASSED : Outcome.REJECTED,
                        passes ? Optional.empty() : Optional.of(PublicationDecision.BELOW_QUALITY_TARGET.name()),
                        Optional.of(sample.score()), sample.measurement(), OptionalLong.empty(), OptionalLong.empty(),
                        Map.of(), recipe.encoding().id()));
                if (passes || index == settings.size() - 1) {
                    return new Selection(index, sample, measurePreparation ? staging.temporaryBytes() : OptionalLong.empty());
                }
            }
            throw new IllegalStateException("The CRF search must contain at least one setting");
        }
    }

    private Av1Encoder.PreparedSamples prepareSamples(Path source, Duration duration, SourceStaging staging,
                                                       Observer observer, boolean prepareReferences, long started, MediaRecipe recipe)
            throws IOException, InterruptedException {
        if (!prepareReferences && recipe.treatment().lut().isEmpty()) {
            return crf -> encoder.sample(source, duration, staging.directory(), crf);
        }
        try {
            staging.checkSourceIdentity();
            return encoder.prepareSamples(source, duration, staging.directory(), recipe.treatment());
        } catch (IOException | InterruptedException failure) {
            observeFailure(observer, Coverage.EXCERPTS, recipe.encoding().crfSettings().getFirst(), recipe.encoding(), started,
                    "SAMPLING_ERROR", failure);
            throw failure;
        }
    }

    private record MediaRecipe(AudioMode audio, VideoTreatment treatment, Av1Encoder.Recipe encoding) {
    }

    private record Selection(int index, Av1Encoder.Sample sample, OptionalLong preparedBytes) {
    }

    private Av1ConversionResult convertAndVerify(Path source, Path destination, Staging staging, int firstSetting,
                                                  QualityTarget target, MediaRecipe recipe, Consumer<Progress> progress,
                                                  Observer observer, Av1Verifier.PreparedSource inspected, StageCosts costs)
            throws IOException, InterruptedException {
        var settings = recipe.encoding().crfSettings();
        for (int index = firstSetting; ; index++) {
            int crf = settings.get(index);
            Path candidate = staging.directory().resolve("candidate-" + crf + ".mkv");
            int attempt = index - firstSetting + 1;
            var encoding = Progress.attempt(ConversionStage.ENCODING, attempt);
            reportStage(progress, costs, encoding);
            long start = System.nanoTime();
            PublicationEvidence evidence = encodeAndVerify(source, candidate, staging, crf, recipe, encoding,
                    progress, observer, start, inspected, costs);
            PublicationDecision decision = PublicationPolicy.assess(target, evidence);
            boolean eligible = decision == PublicationDecision.ELIGIBLE;
            var score = evidence.measurement().map(VmafMeasurement::score);
            var rejection = eligible
                    ? Optional.<String>empty() : Optional.of(decision.name());
            var chroma = evidence.chroma()
                    .filter(measured -> evidence.expectedFrameCount().orElse(0) == measured.frameCount())
                    .map(ChromaReport::from);
            var result = new Av1ConversionResult(destination, target.points(), crf, score,
                    evidence.sourceBytes(), evidence.candidateBytes(), rejection, false,
                    evidence.measurement().flatMap(VmafMeasurement::passages).map(PassageReport::from),
                    evidence.outputAudioCodec(), List.of(), chroma);
            if (eligible) {
                reportStage(progress, costs, Progress.stage(ConversionStage.PUBLISHING));
                observer.beforePublication(staging, candidate, result.withCosts(costs.completed()));
            }
            if (eligible || (recipe.encoding().id().isPresent() && evidence.measurement().isPresent())) {
                // Only associate an integral measurement with the source fingerprint after rechecking it.
                staging.checkSource();
            }
            observer.attempted(new EncodingAttempt(Coverage.FULL_FILE, crf, recipe.encoding().preset(), elapsedSince(start),
                    rejection.isEmpty() ? Outcome.PASSED : Outcome.REJECTED, rejection, score, evidence.measurement(),
                    OptionalLong.of(evidence.sourceBytes()), OptionalLong.of(evidence.candidateBytes()),
                    evidence.mediaChecks(), recipe.encoding().id(), evidence.expectedFrameCount(), evidence.chroma()));

            if ((decision == PublicationDecision.BELOW_QUALITY_TARGET
                    || decision == PublicationDecision.CHROMA_BELOW_THRESHOLD) && index + 1 < settings.size()) {
                staging.discard(candidate);
                continue;
            }
            if (eligible) {
                staging.checkSourceIdentity();
                checkCancelled();
                staging.publish(candidate);
            }
            return result;
        }
    }

    private PublicationEvidence encodeAndVerify(Path source, Path candidate, Staging staging, int crf,
                                                 MediaRecipe recipe, Progress encoding, Consumer<Progress> progress,
                                                 Observer observer, long start, Av1Verifier.PreparedSource inspected,
                                                 StageCosts costs)
            throws IOException, InterruptedException {
        long frames = inspected.frameCount().orElse(0);
        try {
            staging.checkSourceIdentity();
            encoder.encode(source, candidate, crf, recipe.audio(), recipe.treatment(),
                    frames > 0 ? perFrame(encoding, frames, progress) : null);
        } catch (IOException | InterruptedException failure) {
            observeFailure(observer, Coverage.FULL_FILE, crf, recipe.encoding(), start, "ENCODING_ERROR", failure);
            throw failure;
        }
        try {
            var verifying = Progress.attempt(ConversionStage.VERIFYING, encoding.attempt().orElseThrow());
            reportStage(progress, costs, verifying);
            staging.checkSourceIdentity();
            var evidence = frames > 0 ? inspected.verify(candidate, perFrame(verifying, frames, progress))
                    : inspected.verify(candidate);
            staging.checkSourceIdentity();
            return evidence;
        } catch (IOException | InterruptedException failure) {
            observeFailure(observer, Coverage.FULL_FILE, crf, recipe.encoding(), start, "VERIFICATION_ERROR", failure);
            throw failure;
        }
    }

    private static void observeFailure(Observer observer, Coverage scope, int crf, Av1Encoder.Recipe recipe, long start,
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

    private static Consumer<Progress> stagesOnly(Consumer<ConversionStage> listener) {
        return progress -> {
            if (progress.fraction().isEmpty()) {
                listener.accept(progress.step());
            }
        };
    }

    private static LongConsumer perFrame(Progress phase, long totalFrames, Consumer<Progress> listener) {
        return new LongConsumer() {
            private long lastReported = -1;

            @Override
            public void accept(long frames) {
                if (frames >= 0 && frames <= totalFrames && frames > lastReported) {
                    lastReported = frames;
                    listener.accept(new Progress(phase.step(), OptionalDouble.of((double) frames / totalFrames),
                            phase.attempt()));
                }
            }
        };
    }

    private static void report(Consumer<Progress> listener, Progress progress) throws InterruptedException {
        checkCancelled();
        listener.accept(progress);
        checkCancelled();
    }

    private static void reportStage(Consumer<Progress> listener, StageCosts costs, Progress progress)
            throws InterruptedException {
        costs.begin(progress.step());
        report(listener, progress);
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Conversion cancelled");
        }
    }
}
