// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Consumer;
import cernunos.slimdeo.application.conversion.Av1Encoder.PreparedEncoding;
import cernunos.slimdeo.application.conversion.Av1Verifier.PreparedSource;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.Staging;
import cernunos.slimdeo.application.conversion.ConvertAv1.MediaRecipe;
import cernunos.slimdeo.application.conversion.ConvertAv1.Observer;
import cernunos.slimdeo.application.conversion.ConvertAv1.Progress;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Reason;
import cernunos.slimdeo.application.conversion.EncodingAttempt.Outcome;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import static cernunos.slimdeo.application.conversion.Av1SettingSearch.observeFailure;
import static cernunos.slimdeo.application.conversion.ConvertAv1.checkCancelled;
import static cernunos.slimdeo.application.conversion.ConvertAv1.report;
import static cernunos.slimdeo.application.conversion.ConvertAv1.reportStage;

/** Evaluates full-file candidates and publishes exactly one independently verified result. */
final class Av1FullFileConversion {
    private final Av1Encoder encoder;
    private final Staging staging;
    private final MediaRecipe recipe;
    private final Consumer<Progress> progress;
    private final Observer observer;
    private final PreparedSource inspected;
    private final StageCosts costs;
    private final SampledStart sampledStart;
    private final List<CrfSearchTrace.Attempt> attempts;

    Av1FullFileConversion(Av1Encoder encoder, Staging staging, MediaRecipe recipe, Consumer<Progress> progress,
                          Observer observer, PreparedSource inspected, StageCosts costs, SampledStart sampledStart,
                          List<CrfSearchTrace.Attempt> attempts) {
        this.encoder = encoder;
        this.staging = staging;
        this.recipe = recipe;
        this.progress = progress;
        this.observer = observer;
        this.inspected = inspected;
        this.costs = costs;
        this.sampledStart = sampledStart;
        this.attempts = attempts;
    }

    Av1ConversionResult convert(Path source, Path destination, OptionalInt historicalCrf, QualityTarget target)
            throws IOException, InterruptedException {
        var standard = new PreparedEncoding(recipe.encoding(), (candidate, crf, frames) ->
                encoder.encode(source, candidate, crf, recipe.audio(), recipe.treatment(), frames));
        var job = new FullFileJob(source, destination, target);
        boolean learned = FullFileCrfSearch.supportsCrf(historicalCrf.orElse(0));
        int crf = learned ? historicalCrf.getAsInt() : sampledStart.choose();
        var search = new Search(target, crf, learned);
        Trial best = null;
        Av1ConversionResult bestRejection = null;
        for (int attempt = 1; ; attempt++) {
            Path path = staging.directory().resolve("candidate-" + crf + ".mkv");
            Trial current;
            try {
                current = evaluate(job, path, crf, new AttemptProgress(attempt, search.maximumAttempts(), progress), standard);
            } catch (IOException failure) {
                return recoverAvailableWinner(best, path, failure, crf, search);
            }
            Trial winner = current.improves(best) ? current : best;
            bestRejection = CrfRejectionMeasurements.prefer(bestRejection, current.result());
            var next = search.next(crf, current);
            if (next.isEmpty()) {
                var plan = prepareRecovery(job, search, attempt, winner);
                if (plan.isPresent()) {
                    return startRecovery(job, search, current, bestRejection, attempt, plan.orElseThrow());
                }
                if (winner != null || !search.canRecalibrate()) {
                    search.trace(current, next, search.reason());
                    return finish(current, winner, bestRejection, search.snapshot(search.reason()));
                }
                search.trace(current, next, Reason.RESTART_FROM_EXCERPTS);
                next = recalibrate(search, current);
                if (next.isEmpty()) {
                    return bestRejection.withSearchTrace(search.snapshot(search.reason()));
                }
                crf = next.getAsInt();
                continue;
            }
            search.trace(current, next, search.reason());
            observe(current);
            // Only the smallest eligible candidate travels into the next attempt.
            Trial discard = winner == current ? best : current;
            if (discard != null) {
                staging.discard(discard.path());
            }
            best = winner;
            crf = next.getAsInt();
        }
    }

    private Av1ConversionResult startRecovery(FullFileJob job, Search search, Trial current,
                                              Av1ConversionResult bestRejection, int primaryTrials, RecoveryPlan plan)
            throws IOException, InterruptedException {
        search.trace(current, OptionalInt.of(plan.seed()), Reason.RECOVERY_RECIPE);
        observe(current);
        staging.discard(current.path());
        return recover(job, search, bestRejection, primaryTrials, plan);
    }

    private Optional<RecoveryPlan> prepareRecovery(FullFileJob job, Search search, int primaryTrials, Trial winner)
            throws IOException, InterruptedException {
        int budget = RecoveryCrfSearch.remaining(primaryTrials, search.slowest());
        if (winner != null || budget == 0 || job.target() != QualityTarget.VMAF_95) {
            return Optional.empty();
        }
        var boundary = search.active.recoveryBoundary();
        if (boundary.isEmpty()) {
            return Optional.empty();
        }
        staging.checkSourceIdentity();
        checkCancelled();
        var recovery = encoder.prepareRecovery(job.source(), staging.directory(), recipe.audio(), recipe.treatment());
        if (recovery.isEmpty()) {
            return Optional.empty();
        }
        var alternate = recovery.orElseThrow();
        var measured = boundary.orElseThrow();
        var learned = observer.suggestedCrf(alternate.encoding().recipe());
        return Optional.of(new RecoveryPlan(alternate.encoding(), measured, budget, measured.seed(alternate.kind(), learned)));
    }

    private Av1ConversionResult recover(FullFileJob job, Search search, Av1ConversionResult bestRejection,
                                        int primaryTrials, RecoveryPlan plan) throws IOException, InterruptedException {
        int crf = plan.seed();
        int maximum = Math.max(search.maximumAttempts(), primaryTrials + plan.budget());
        for (int attempt = 1; ; attempt++) {
            var path = staging.directory().resolve("recovery-candidate-" + crf + ".mkv");
            var encoding = new AttemptProgress(primaryTrials + attempt, maximum, progress);
            var current = evaluate(job, path, crf, encoding, plan.encoding());
            var next = attempt < plan.budget() ? plan.boundary().next(crf, current.decision(), current.candidate().evidence())
                    : OptionalInt.empty();
            var reason = recoveryReason(current, next);
            search.trace(current, next, reason);
            bestRejection = CrfRejectionMeasurements.prefer(bestRejection, current.result());
            if (next.isEmpty()) {
                return finish(current, current.eligible() ? current : null, bestRejection, search.snapshot(reason));
            }
            observe(current);
            staging.discard(path);
            crf = next.getAsInt();
        }
    }

    private static Reason recoveryReason(Trial trial, OptionalInt next) {
        if (trial.eligible()) {
            return Reason.PUBLISHED;
        }
        if (!FullFileCrfSearch.canExplore(trial.decision())) {
            return Reason.VERIFICATION_FAILED;
        }
        if (next.isEmpty()) {
            return Reason.RECOVERY_ENDED;
        }
        return trial.decision() == PublicationDecision.NO_SIZE_GAIN ? Reason.SIZE_EXCESS : Reason.QUALITY_SHORTFALL;
    }

    private Av1ConversionResult recoverAvailableWinner(Trial best, Path current, IOException failure, int crf, Search search)
            throws IOException, InterruptedException {
        if (best == null || !ConversionFailure.isWorkspaceFull(failure) || failure.getSuppressed().length != 0) {
            throw failure;
        }
        discardPartial(current);
        attempts.add(new CrfSearchTrace.Attempt(CrfSearchTrace.Phase.FULL_FILE, crf, Optional.empty(),
                OptionalLong.empty(), CrfSearchTrace.Outcome.UNKNOWN, CrfSearchTrace.Outcome.UNKNOWN,
                OptionalInt.empty(), Reason.WORKSPACE_FULL, OptionalLong.empty(), traceRecipe(recipe.encoding())));
        return publish(best, false, search.snapshot(Reason.WORKSPACE_FULL));
    }

    private OptionalInt recalibrate(Search search, Trial current) throws IOException, InterruptedException {
        observe(current);
        staging.discard(current.path());
        return search.recalibrate(sampledStart.choose());
    }

    @FunctionalInterface
    interface SampledStart {
        int choose() throws IOException, InterruptedException;
    }

    private final class Search {
        private final QualityTarget target;
        private final boolean historicalStart;
        private final int maximumAttempts;
        private final FullFileCrfSearch active;
        private boolean recalibrated;
        private Duration slowest = Duration.ZERO;

        Search(QualityTarget target, int crf, boolean historicalStart) {
            this.target = target;
            this.historicalStart = historicalStart;
            active = policy(crf);
            maximumAttempts = active.maximumAttempts() * (historicalStart ? 2 : 1);
        }

        int maximumAttempts() {
            return maximumAttempts;
        }

        boolean canRecalibrate() {
            return historicalStart && !recalibrated && active.canRecalibrate();
        }

        OptionalInt next(int crf, Trial trial) {
            var elapsed = elapsedSince(trial.started());
            if (elapsed.compareTo(slowest) > 0) {
                slowest = elapsed;
            }
            return active.next(crf, trial.decision(), trial.candidate().evidence());
        }

        Duration slowest() {
            return slowest;
        }

        OptionalInt recalibrate(int crf) {
            recalibrated = true;
            return active.reseed(crf);
        }

        void trace(Trial trial, OptionalInt next, Reason reason) {
            var evidence = trial.candidate().evidence();
            var quality = evidence.measurement()
                    .filter(measurement -> measurement.coverage() == Coverage.FULL_FILE
                            && evidence.expectedFrameCount().isPresent()
                            && evidence.expectedFrameCount().equals(measurement.frameCount()))
                    .map(measurement -> outcome(measurement.score().compareTo(target.minimumScore()) >= 0))
                    .orElse(CrfSearchTrace.Outcome.UNKNOWN);
            attempts.add(new CrfSearchTrace.Attempt(CrfSearchTrace.Phase.FULL_FILE, trial.result().crf(),
                    trial.result().vmafScore(), OptionalLong.of(evidence.candidateBytes()), quality,
                    outcome(evidence.candidateBytes() < evidence.sourceBytes()), next, reason,
                    OptionalLong.of(elapsedSince(trial.started()).toMillis()), traceRecipe(trial.recipe())));
        }

        CrfSearchTrace snapshot(Reason reason) {
            var origin = historicalStart ? CrfSearchTrace.Origin.HISTORY : CrfSearchTrace.Origin.EXCERPTS;
            return new CrfSearchTrace(origin, attempts, reason);
        }

        Reason reason() {
            return active.lastReason();
        }

        private FullFileCrfSearch policy(int crf) {
            return new FullFileCrfSearch(recipe.encoding().crfSettings(), crf, target,
                    encoder.supportsAdaptiveCrf());
        }
    }

    private static CrfSearchTrace.Outcome outcome(boolean met) {
        return met ? CrfSearchTrace.Outcome.MET : CrfSearchTrace.Outcome.MISSED;
    }

    private static Optional<String> traceRecipe(Av1Encoder.Recipe recipe) {
        return recipe.id().filter(PublicationReceipt.Recipe::qualified);
    }

    private Av1ConversionResult finish(Trial current, Trial winner, Av1ConversionResult bestRejection, CrfSearchTrace trace)
            throws IOException, InterruptedException {
        if (current == winner) {
            return publish(winner, true, trace);
        }
        observe(current);
        return winner == null ? bestRejection.withSearchTrace(trace) : publish(winner, false, trace);
    }

    private void discardPartial(Path path) throws IOException {
        try {
            staging.discard(path);
        } catch (NoSuchFileException alreadyRemoved) {
            // The encoder may have failed before writing a candidate or cleaned it itself.
        }
    }

    private Trial evaluate(FullFileJob job, Path candidate, int crf, AttemptProgress encoding, PreparedEncoding selected)
            throws IOException, InterruptedException {
        reportStage(progress, costs, encoding.snapshot(ConversionStage.ENCODING));
        long start = System.nanoTime();
        var verified = encodeAndVerify(candidate, crf, encoding, start, selected);
        var decision = PublicationPolicy.assess(job.target(), verified.evidence());
        var result = verified.assessment(job.destination(), job.target(), crf, decision, selected.recipe(),
                recipe.audio(), recipe.treatment().lut().isPresent());
        return new Trial(candidate, verified, decision, result, encoding, start, selected.recipe());
    }

    private Av1ConversionResult publish(Trial winner, boolean unrecorded, CrfSearchTrace trace)
            throws IOException, InterruptedException {
        reportStage(progress, costs, Progress.stage(ConversionStage.PUBLISHING));
        var verified = winner.candidate();
        var read = winner.encoding().candidateRead(ConversionStage.PUBLISHING);
        verified.requireUnchanged(staging, read);
        var fingerprint = verified.fingerprint();
        var result = winner.result().withSearchTrace(trace);
        observer.beforePublication(fingerprint, result.withCosts(costs.completed()));
        recheckSource(winner, ConversionStage.PUBLISHING);
        if (unrecorded) {
            record(winner);
        }
        verified.requireUnchanged(staging, read);
        staging.checkSourceIdentity();
        checkCancelled();
        staging.publish(fingerprint);
        return result;
    }

    private void observe(Trial trial) throws IOException, InterruptedException {
        var phase = ConversionStage.VERIFYING;
        var verified = trial.candidate();
        verified.requireUnchanged(staging, trial.encoding().candidateRead(phase));
        if (trial.eligible() || (trial.recipe().id().isPresent() && verified.evidence().measurement().isPresent())) {
            recheckSource(trial, phase);
        }
        record(trial);
    }

    private void recheckSource(Trial trial, ConversionStage phase) throws IOException, InterruptedException {
        var attempt = trial.encoding().snapshot(phase).attempt();
        staging.checkSource(read -> progress.accept(Progress.fingerprint(phase, attempt, read)));
        report(progress, Progress.stage(phase));
    }

    private void record(Trial trial) throws IOException {
        var evidence = trial.candidate().evidence();
        var result = trial.result();
        observer.attempted(new EncodingAttempt(Coverage.FULL_FILE, result.crf(), trial.recipe().preset(),
                elapsedSince(trial.started()), trial.eligible() ? Outcome.PASSED : Outcome.REJECTED,
                result.rejectionCode(), result.vmafScore(), evidence.measurement(),
                OptionalLong.of(evidence.sourceBytes()), OptionalLong.of(evidence.candidateBytes()),
                evidence.mediaChecks(), trial.recipe().id(), evidence.expectedFrameCount(), evidence.chroma()));
    }

    private VerifiedCandidate encodeAndVerify(Path candidate, int crf, AttemptProgress encoding, long start,
                                               PreparedEncoding selected)
            throws IOException, InterruptedException {
        long frames = inspected.frameCount().orElse(0);
        try {
            staging.checkSourceIdentity();
            encoding.during(ConversionStage.ENCODING, () -> {
                selected.encoder().encode(candidate, crf, frames > 0 ? encoding.frames(ConversionStage.ENCODING, frames) : null);
                return null;
            });
        } catch (IOException | InterruptedException failure) {
            observeFailure(observer, Coverage.FULL_FILE, crf, selected.recipe(), start, "ENCODING_ERROR", failure);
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
            observeFailure(observer, Coverage.FULL_FILE, crf, selected.recipe(), start, "VERIFICATION_ERROR", failure);
            throw failure;
        }
    }

    private static Duration elapsedSince(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }

    private record FullFileJob(Path source, Path destination, QualityTarget target) { }

    private record RecoveryPlan(PreparedEncoding encoding, RecoveryCrfSearch.Boundary boundary, int budget, int seed) { }

    private record Trial(Path path, VerifiedCandidate candidate, PublicationDecision decision, Av1ConversionResult result,
                         AttemptProgress encoding, long started, Av1Encoder.Recipe recipe) {
        boolean eligible() {
            return decision == PublicationDecision.ELIGIBLE;
        }

        boolean improves(Trial previous) {
            return eligible() && (previous == null || result.candidateBytes() < previous.result.candidateBytes());
        }
    }
}
