// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import cernunos.slimdeo.application.files.ReadProgress;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.function.Consumer;
import cernunos.slimdeo.application.conversion.Av1SettingSearch.SamplingMode;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.CandidateFingerprint;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.SourceStaging;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.Staging;
import cernunos.slimdeo.domain.batch.FileIdentity;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.QualityTarget;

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

        /** A local hint for the first full encode. The resulting candidate still needs independent proof. */
        default OptionalInt suggestedCrf(Av1Encoder.Recipe recipe) throws InterruptedException {
            return OptionalInt.empty();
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
                var trace = new ArrayList<CrfSearchTrace.Attempt>();
                var fullFile = new Av1FullFileConversion(encoder, staging, recipe, progress, observer, inspected, costs,
                        () -> sampledCrf(input, inspected, staging, target, recipe, progress, observer, reuse, costs,
                                trace::add), trace);
                var historicalCrf = encoder.supportsAdaptiveCrf()
                        ? observer.suggestedCrf(recipe.encoding()) : OptionalInt.empty();
                result = fullFile.convert(input, output, historicalCrf, target);
                costs.finish();
                result = result.withCosts(costs.completed());
            }
        } catch (IOException failure) {
            // A cleanup error after a completed attempt does not undo an already published file.
            if (result != null) {
                return result.withCleanupWarning();
            }
            if ((failure instanceof InterruptedIOException || failure instanceof ClosedByInterruptException)
                    && Thread.interrupted()) {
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
        var selection = settingSearch.choose(source, inspected.duration(), staging, target, NO_OBSERVER, recipe, treatment, mode, progress, attempt -> { });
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

    record MediaRecipe(AudioMode audio, VideoTreatment treatment, Av1Encoder.Recipe encoding) { }

    private int sampledCrf(Path input, Av1Verifier.PreparedSource inspected, Staging staging, QualityTarget target,
                           MediaRecipe recipe, Consumer<Progress> progress, Observer observer, boolean reuse,
                           StageCosts costs, Consumer<CrfSearchTrace.Attempt> trace)
            throws IOException, InterruptedException {
        reportStage(progress, costs, Progress.stage(ConversionStage.SAMPLING));
        var mode = reuse ? SamplingMode.PREPARED : SamplingMode.DIRECT;
        var selection = settingSearch.choose(input, inspected.duration(), staging, target, observer, recipe.encoding(),
                recipe.treatment(), mode, progress, trace);
        return recipe.encoding().crfSettings().get(selection.index());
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

    static void report(Consumer<Progress> listener, Progress progress) throws InterruptedException {
        checkCancelled();
        listener.accept(progress);
        checkCancelled();
    }

    static void reportStage(Consumer<Progress> listener, StageCosts costs, Progress progress)
            throws InterruptedException {
        costs.begin(progress.step());
        report(listener, progress);
    }

    static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Conversion cancelled");
        }
    }
}
