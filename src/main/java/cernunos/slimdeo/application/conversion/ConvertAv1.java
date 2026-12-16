// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import cernunos.slimdeo.application.files.ReadProgress;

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
import cernunos.slimdeo.application.conversion.Av1SettingSearch.SamplingMode;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.CandidateFingerprint;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.SourceStaging;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.Staging;
import cernunos.slimdeo.application.conversion.EncodingAttempt.Outcome;
import cernunos.slimdeo.domain.batch.FileIdentity;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import static cernunos.slimdeo.application.conversion.Av1SettingSearch.observeFailure;

/** Tunes an AV1 conversion and publishes it only after the full candidate passes verification. */
public final class ConvertAv1 {
    public record Progress(ConversionStage step, OptionalDouble fraction, OptionalInt attempt,
                           Optional<ReadProgress> fingerprint, Optional<AttemptDetails> attemptDetails) {
        public Progress(ConversionStage step, OptionalDouble fraction, OptionalInt attempt, Optional<ReadProgress> fingerprint) {
            this(step, fraction, attempt, fingerprint, Optional.empty());
        }
        public Progress(ConversionStage step, OptionalDouble fraction, OptionalInt attempt) {
            this(step, fraction, attempt, Optional.empty());
        }

        static Progress fingerprint(ConversionStage step, OptionalInt attempt, ReadProgress read) {
            return new Progress(step, read.fraction(), attempt, Optional.of(read));
        }
        static Progress stage(ConversionStage step) {
            return new Progress(step, OptionalDouble.empty(), OptionalInt.empty());
        }

    }

    public interface Observer {
        default void sourceIdentified(Optional<String> sourceSha256) throws IOException, InterruptedException {
        }

        default void attempted(EncodingAttempt attempt) throws IOException {
        }

        /** Records the verified candidate before the destination is created. */
        default void beforePublication(CandidateFingerprint candidate, Av1ConversionResult verifiedResult)
                throws IOException, InterruptedException {
        }
    }

    private static final Observer NO_OBSERVER = new Observer() { };
    private static final QualityTarget DEFAULT_TARGET = QualityTarget.VMAF_95;

    private final Av1Encoder encoder;
    private final Av1SettingSearch settingSearch;
    private final Av1Verifier verifier;
    private final ConversionWorkspace workspace;
    private final EncodingToolsProbe tools;

    public ConvertAv1(Av1Encoder encoder, Av1Verifier verifier, ConversionWorkspace workspace, EncodingToolsProbe tools) {
        this.encoder = encoder;
        this.settingSearch = new Av1SettingSearch(encoder);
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
        return convert(source, destination, targetVmaf, audioMode, treatment, stagesOnly(progress), null, NO_OBSERVER, true, Optional.empty());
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
        return convert(source, destination, targetVmaf, audioMode, treatment, progress, status, observer, false, Optional.empty());
    }

    /** A frozen batch must bind its approved source to the workspace's actual observation. */
    public Av1ConversionResult convertApprovedAfterToolCheck(FileIdentity approved, Path destination, BatchRecipe recipe,
                                                            Consumer<Progress> progress, Observer observer,
                                                            EncodingToolStatus status) throws IOException, InterruptedException {
        return convert(approved.canonicalPath(), destination, recipe.targetVmaf(), recipe.audioMode(), recipe.videoTreatment(),
                progress, status, observer, false, Optional.of(approved));
    }

    private Av1ConversionResult convert(Path source, Path destination, int targetVmaf, AudioMode audioMode,
                                        VideoTreatment treatment, Consumer<Progress> progress,
                                        EncodingToolStatus status, Observer observer,
                                        boolean checkTools, Optional<FileIdentity> approved)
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
            try (Staging staging = workspace.open(input, output, read -> progress.accept(
                    Progress.fingerprint(ConversionStage.VALIDATING, OptionalInt.empty(), read)))) {
                report(progress, Progress.stage(ConversionStage.VALIDATING));
                costs.attach(staging);
                if (approved.isPresent() && !approved.equals(staging.observedSourceIdentity())) {
                    throw new ConversionPreflightException(Reason.SOURCE_CHANGED);
                }
                observer.sourceIdentified(staging.sourceSha256());
                staging.checkSourceIdentity();
                boolean reuse = canReuse(staging, activeTools);
                var inspected = verifier.prepareSource(input, staging.directory(), audioMode, reuse, treatment);
                var recipe = new MediaRecipe(audioMode, treatment, encoder.recipe(input, staging.directory()));
                reportStage(progress, costs, Progress.stage(ConversionStage.SAMPLING));
                var mode = reuse ? SamplingMode.PREPARED : SamplingMode.DIRECT;
                var selection = settingSearch.choose(input, inspected.duration(), staging, target, observer, recipe.encoding(),
                        treatment, mode, progress);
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
        return analyze(source, sourceBytes, targetVmaf, audioMode, treatment, status, ignored -> { });
    }

    public Av1Analysis analyze(Path source, long sourceBytes, int targetVmaf, AudioMode audioMode, VideoTreatment treatment,
                               EncodingToolStatus status, Consumer<Progress> progress) throws IOException, InterruptedException {
        QualityTarget target = QualityTarget.forPoints(targetVmaf);
        report(progress, Progress.stage(ConversionStage.VALIDATING));
        try (var costs = new StageCosts()) {
            costs.begin(ConversionStage.VALIDATING);
            try (SourceStaging staging = workspace.openAnalysis(source)) {
                costs.attach(staging);
                try {
                    return analyzeStaged(source, sourceBytes, target, audioMode, treatment, staging, costs, progress);
                } catch (AnalysisBudgetExceededException exhausted) {
                    report(progress, Progress.stage(ConversionStage.VALIDATING));
                    staging.checkSource();
                    costs.finish();
                    throw exhausted.withCosts(costs.completed());
                }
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

    private Av1Analysis analyzeStaged(Path source, long sourceBytes, QualityTarget target, AudioMode audioMode,
                                     VideoTreatment treatment, SourceStaging staging, StageCosts costs, Consumer<Progress> progress)
            throws IOException, InterruptedException {
        var inspected = verifier.prepareAnalysis(source, staging.directory(), audioMode, treatment);
        var recipe = inspected.boundedPreflight() ? encoder.recipeForBoundedAnalysis(source, staging.directory())
                : encoder.recipe(source, staging.directory());
        reportStage(progress, costs, Progress.stage(ConversionStage.SAMPLING));
        var mode = inspected.boundedPreflight() ? SamplingMode.BOUNDED_ANALYSIS : SamplingMode.ANALYSIS;
        var selection = settingSearch.choose(source, inspected.duration(), staging, target, NO_OBSERVER, recipe, treatment, mode, progress);
        var sample = selection.sample();
        boolean reaches = sample.score().compareTo(target.minimumScore()) >= 0;
        var mkv = reaches ? inspected.estimateMkvSize(sample) : MkvSizeEstimate.Unavailable.SAMPLE_BELOW_TARGET;
        report(progress, Progress.stage(ConversionStage.VALIDATING));
        staging.checkSource();
        costs.finish();
        return Av1Analysis.fromSample(recipe.crfSettings().get(selection.index()), sample, sourceBytes, reaches,
                costs.completed(), mkv, inspected, selection.preparedBytes());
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

    private record MediaRecipe(AudioMode audio, VideoTreatment treatment, Av1Encoder.Recipe encoding) {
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
            var encoding = new AttemptProgress(attempt, settings.size() - firstSetting, progress);
            reportStage(progress, costs, encoding.snapshot(ConversionStage.ENCODING));
            long start = System.nanoTime();
            var verified = encodeAndVerify(source, candidate, staging, crf, recipe, encoding,
                    progress, observer, start, inspected, costs);
            PublicationEvidence evidence = verified.evidence();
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
            }
            var proof = verified.fingerprint();
            var proofRead = encoding.candidateRead(eligible ? ConversionStage.PUBLISHING : ConversionStage.VERIFYING);
            verified.requireUnchanged(staging, proofRead);
            if (eligible) {
                observer.beforePublication(proof, result.withCosts(costs.completed()));
            }
            recheckMeasuredSource(staging, recipe, evidence, eligible, attempt, progress);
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
                verified.requireUnchanged(staging, proofRead);
                staging.checkSourceIdentity();
                checkCancelled();
                staging.publish(proof);
            }
            return result;
        }
    }

    private static void recheckMeasuredSource(Staging staging, MediaRecipe recipe, PublicationEvidence evidence,
                                              boolean eligible, int attempt, Consumer<Progress> progress)
            throws IOException, InterruptedException {
        if (eligible || (recipe.encoding().id().isPresent() && evidence.measurement().isPresent())) {
            // Only associate an integral measurement with the source fingerprint after rechecking it.
            var phase = eligible ? ConversionStage.PUBLISHING : ConversionStage.VERIFYING;
            staging.checkSource(read -> progress.accept(Progress.fingerprint(phase, OptionalInt.of(attempt), read)));
            report(progress, Progress.stage(phase));
        }
    }

    private VerifiedCandidate encodeAndVerify(Path source, Path candidate, Staging staging, int crf,
                                                 MediaRecipe recipe, AttemptProgress encoding, Consumer<Progress> progress,
                                                 Observer observer, long start, Av1Verifier.PreparedSource inspected,
                                                 StageCosts costs)
            throws IOException, InterruptedException {
        long frames = inspected.frameCount().orElse(0);
        try {
            staging.checkSourceIdentity();
            encoding.during(ConversionStage.ENCODING, () -> {
                encoder.encode(source, candidate, crf, recipe.audio(), recipe.treatment(),
                        frames > 0 ? encoding.frames(ConversionStage.ENCODING, frames) : null);
                return null;
            });
        } catch (IOException | InterruptedException failure) {
            observeFailure(observer, Coverage.FULL_FILE, crf, recipe.encoding(), start, "ENCODING_ERROR", failure);
            throw failure;
        }
        try {
            reportStage(progress, costs, encoding.snapshot(ConversionStage.VERIFYING));
            staging.checkSourceIdentity();
            var fingerprint = staging.fingerprintCandidate(candidate, encoding.candidateRead(ConversionStage.VERIFYING));
            report(progress, encoding.snapshot(ConversionStage.VERIFYING));
            var evidence = frames > 0 ? inspected.verify(candidate, encoding.frames(ConversionStage.VERIFYING, frames))
                    : inspected.verify(candidate);
            if (fingerprint.identity().sizeBytes() != evidence.candidateBytes()) {
                throw new IOException("The verified candidate size differs from its fingerprint");
            }
            staging.checkSourceIdentity();
            return new VerifiedCandidate(fingerprint, evidence);
        } catch (IOException | InterruptedException failure) {
            observeFailure(observer, Coverage.FULL_FILE, crf, recipe.encoding(), start, "VERIFICATION_ERROR", failure);
            throw failure;
        }
    }

    private static Duration elapsedSince(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }

    private static Consumer<Progress> stagesOnly(Consumer<ConversionStage> listener) {
        return new Consumer<>() {
            private ConversionStage previous;

            @Override
            public void accept(Progress progress) {
                if (progress.fraction().isEmpty() && progress.fingerprint().isEmpty() && previous != progress.step()) {
                    previous = progress.step();
                    listener.accept(previous);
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
