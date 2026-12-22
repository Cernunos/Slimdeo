// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.IntStream;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Reason;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement;

/** Chooses the next full-file attempt from measurements. The publisher owns the retained file. */
final class FullFileCrfSearch {
    private static final int MIN_CRF = 1;
    private static final int MAX_CRF = 63;
    private static final int STANDARD_ADAPTIVE_ATTEMPTS = 4;
    private static final int NEAR_STEP = 2;
    private static final int WIDE_STEP = 5;
    private static final int NEAR_SIZE_MARGIN_DIVISOR = 20;
    private static final BigDecimal REFINEMENT_HEADROOM = new BigDecimal("0.25");
    private static final BigDecimal WIDE_STEP_DEFICIT = new BigDecimal("0.5");

    private final List<Integer> grid;
    private final QualityTarget target;
    private final boolean adaptive;
    private final int maximumAttempts;
    private final List<Trial> trials = new ArrayList<>();
    private int phaseAttempts;
    private boolean boundaryProbed;
    private Reason lastReason = Reason.NO_JUSTIFIED_NEXT_CRF;

    FullFileCrfSearch(List<Integer> grid, int startCrf, QualityTarget target, boolean adaptive) {
        this.grid = List.copyOf(grid);
        this.target = target;
        this.adaptive = adaptive;
        int first = grid.indexOf(startCrf);
        if (!adaptive && first < 0) {
            throw new IllegalArgumentException("The first CRF must belong to the configured grid.");
        }
        maximumAttempts = adaptive ? STANDARD_ADAPTIVE_ATTEMPTS + 1 : grid.size() - first;
    }

    int maximumAttempts() {
        return maximumAttempts;
    }

    Reason lastReason() {
        return lastReason;
    }

    /** A sampled seed can extend the search, with all earlier full-file measurements still in force. */
    OptionalInt reseed(int crf) {
        phaseAttempts = 0;
        return trials.stream().filter(trial -> trial.crf() == crf).findFirst()
                .map(this::approach).orElseGet(() -> OptionalInt.of(crf));
    }

    boolean canRecalibrate() {
        return lastReason != Reason.VERIFICATION_FAILED && !boundaryProbed && measuredInterval() == null;
    }

    Optional<RecoveryCrfSearch.Boundary> recoveryBoundary() {
        if (trials.isEmpty() || lastReason == Reason.VERIFICATION_FAILED) {
            return Optional.empty();
        }
        var points = trials.stream().filter(Trial::suitableForRecovery)
                .map(trial -> new RecoveryCrfSearch.Point(trial.crf(), trial.evidence().candidateBytes())).toList();
        return RecoveryCrfSearch.sizeBoundary(points, trials.getFirst().evidence().sourceBytes());
    }

    OptionalInt next(int crf, PublicationDecision decision, PublicationEvidence evidence) {
        if (!canExplore(decision)) {
            return stop(Reason.VERIFICATION_FAILED);
        }
        if (!adaptive) {
            return nextGridSetting(crf, decision);
        }
        Trial current = new Trial(crf, decision, evidence);
        trials.add(current);
        phaseAttempts++;
        var best = trials.stream()
                .filter(trial -> trial.decision() == PublicationDecision.ELIGIBLE)
                .min(Comparator.comparingLong(trial -> trial.evidence().candidateBytes()));
        if (phaseAttempts >= STANDARD_ADAPTIVE_ATTEMPTS) {
            return afterStandardBudget(best.isPresent());
        }
        return best.map(this::refine).orElseGet(() -> approach(current));
    }

    private OptionalInt afterStandardBudget(boolean hasWinner) {
        var interval = hasWinner ? null : measuredInterval();
        if (interval != null && !hasUnmeasuredSetting(interval)) {
            return stop(Reason.MEASURED_BRACKET_EXHAUSTED);
        }
        if (interval != null && phaseAttempts == STANDARD_ADAPTIVE_ATTEMPTS) {
            return probe(interval, Reason.EXTRA_BRACKET_PROBE);
        }
        return stop(Reason.BUDGET_EXHAUSTED);
    }

    private OptionalInt nextGridSetting(int crf, PublicationDecision decision) {
        if (!qualityBelow(decision)) {
            return stop(decision == PublicationDecision.ELIGIBLE ? Reason.PUBLISHED : Reason.NO_JUSTIFIED_NEXT_CRF);
        }
        int following = grid.indexOf(crf) + 1;
        if (following >= grid.size()) {
            return stop(Reason.NO_JUSTIFIED_NEXT_CRF);
        }
        lastReason = Reason.LEGACY_ORDER;
        return OptionalInt.of(grid.get(following));
    }

    private OptionalInt refine(Trial best) {
        if (qualityMargin(best.evidence()).compareTo(REFINEMENT_HEADROOM) <= 0) {
            return stop(Reason.TARGET_MARGIN);
        }
        int upper = firstQualityFailureFrom(best.crf() + 1);
        int desired = upper <= MAX_CRF ? midpoint(best.crf(), upper) : best.crf() + NEAR_STEP;
        return choose(best.crf() + 1, upper - 1, desired, Reason.REFINE_ELIGIBLE);
    }

    private OptionalInt approach(Trial current) {
        var interval = measuredInterval();
        if (interval != null) {
            return hasUnmeasuredSetting(interval) ? probe(interval, Reason.MEASURED_BRACKET)
                    : stop(Reason.MEASURED_BRACKET_EXHAUSTED);
        }
        // A single publication reason can conceal both failures. Without a supported interval,
        // conflicting size and quality observations no longer justify a directional move.
        if (trials.stream().anyMatch(Trial::missesSize) && trials.stream().anyMatch(Trial::missesQuality)) {
            return probeNearSizeBoundary(current);
        }
        int crf = current.crf();
        return current.missesSize()
                ? choose(crf + 1, MAX_CRF, crf + WIDE_STEP, Reason.SIZE_EXCESS)
                : choose(MIN_CRF, crf - 1, crf - qualityStep(current.evidence()), Reason.QUALITY_SHORTFALL);
    }

    private OptionalInt probe(Interval interval, Reason reason) {
        return choose(interval.lower() + 1, interval.upper() - 1, midpoint(interval.lower(), interval.upper()), reason);
    }

    private Interval measuredInterval() {
        var ordered = trials.stream().sorted(Comparator.comparingInt(Trial::crf)).toList();
        Interval best = null;
        Trial lower = null;
        // Measurements meeting one constraint establish the opposing bounds. An observed dual miss narrows their overlap.
        for (Trial trial : ordered) {
            if (trial.passesQualityAlone()) {
                lower = trial;
            } else if (lower != null && trial.passesSizeAlone()) {
                var interval = narrowInterval(lower.crf(), trial.crf());
                if (best == null || preferred(interval, best)) {
                    best = interval;
                }
                lower = null;
            }
        }
        return best;
    }

    private Interval narrowInterval(int lower, int upper) {
        var inside = trials.stream().filter(trial -> lower < trial.crf() && trial.crf() < upper).toList();
        int sizeBound = inside.stream().filter(Trial::missesSize).mapToInt(Trial::crf).max().orElse(lower);
        int qualityBound = inside.stream().filter(Trial::missesQuality).mapToInt(Trial::crf).min().orElse(upper);
        return new Interval(sizeBound, qualityBound);
    }

    private boolean preferred(Interval candidate, Interval current) {
        return hasUnmeasuredSetting(candidate)
                && (!hasUnmeasuredSetting(current) || candidate.width() <= current.width());
    }

    private boolean hasUnmeasuredSetting(Interval interval) {
        return IntStream.range(interval.lower() + 1, interval.upper()).anyMatch(this::unmeasured);
    }

    private OptionalInt probeNearSizeBoundary(Trial current) {
        if (boundaryProbed || !nearDoubleMiss(current)) {
            return stop(Reason.STOP_CONFLICTING_CONSTRAINTS);
        }
        boolean observedQualityBound = trials.stream().anyMatch(trial -> trial.crf() < current.crf()
                && trial.passesQualityAlone());
        if (!observedQualityBound && !adjacentSizeConflict(current)) {
            return stop(Reason.STOP_CONFLICTING_CONSTRAINTS);
        }
        boundaryProbed = true;
        int next = current.crf() + 1;
        return choose(next, next, next, Reason.NEAR_SIZE_BOUNDARY_PROBE);
    }

    private boolean adjacentSizeConflict(Trial current) {
        // A near-target dual miss and a nearby measured smaller output justify the intervening CRF.
        // A new excerpt grid can instead send a long job back to settings far outside this size boundary.
        return current.suitableForRecovery() && qualityMargin(current.evidence()).abs().compareTo(REFINEMENT_HEADROOM) <= 0
                && trials.stream().anyMatch(trial -> trial.crf() == current.crf() + 2 && trial.passesSizeAlone()
                        && trial.suitableForRecovery());
    }

    private boolean nearDoubleMiss(Trial trial) {
        var evidence = trial.evidence();
        return trial.missesQuality() && trial.missesSize()
                && trial.crf() < MAX_CRF
                && evidence.candidateBytes() - evidence.sourceBytes() <= evidence.sourceBytes() / NEAR_SIZE_MARGIN_DIVISOR
                && qualityMargin(evidence).abs().compareTo(BigDecimal.ONE) <= 0;
    }

    private int firstQualityFailureFrom(int crf) {
        return trials.stream()
                .filter(trial -> qualityBelow(trial.decision()) && trial.crf() >= crf)
                .mapToInt(Trial::crf).min().orElse(MAX_CRF + 1);
    }

    private int qualityStep(PublicationEvidence evidence) {
        long saving = evidence.sourceBytes() - evidence.candidateBytes();
        var deficit = qualityMargin(evidence).negate();
        return saving > 0 && saving >= evidence.sourceBytes() / 5
                && deficit.compareTo(WIDE_STEP_DEFICIT) >= 0 ? WIDE_STEP : NEAR_STEP;
    }

    private BigDecimal qualityMargin(PublicationEvidence evidence) {
        return evidence.measurement().map(VmafMeasurement::score)
                .orElse(target.minimumScore()).subtract(target.minimumScore());
    }

    private OptionalInt choose(int lower, int upper, int desired, Reason reason) {
        var next = IntStream.rangeClosed(lower, upper)
                .filter(this::unmeasured)
                .boxed().min(Comparator.comparingInt(crf -> Math.abs(crf - desired)))
                .stream().mapToInt(Integer::intValue).findFirst();
        lastReason = next.isPresent() ? reason : Reason.NO_JUSTIFIED_NEXT_CRF;
        return next;
    }

    private boolean unmeasured(int crf) {
        return trials.stream().noneMatch(trial -> trial.crf() == crf);
    }

    private OptionalInt stop(Reason reason) {
        lastReason = reason;
        return OptionalInt.empty();
    }

    private static int midpoint(int lower, int upper) {
        return lower + (upper - lower) / 2;
    }

    static boolean supportsCrf(int crf) {
        return crf >= MIN_CRF && crf <= MAX_CRF;
    }

    static boolean canExplore(PublicationDecision decision) {
        return decision == PublicationDecision.ELIGIBLE || decision == PublicationDecision.NO_SIZE_GAIN
                || qualityBelow(decision);
    }

    private static boolean qualityBelow(PublicationDecision decision) {
        return decision == PublicationDecision.BELOW_QUALITY_TARGET || decision == PublicationDecision.CHROMA_BELOW_THRESHOLD;
    }

    private record Trial(int crf, PublicationDecision decision, PublicationEvidence evidence) {
        boolean suitableForRecovery() {
            return (decision == PublicationDecision.BELOW_QUALITY_TARGET || decision == PublicationDecision.NO_SIZE_GAIN)
                    && evidence.chroma().filter(chroma -> evidence.expectedFrameCount().orElse(0) == chroma.frameCount())
                    .filter(chroma -> chroma.minimumCbPsnr().min(chroma.minimumCrPsnr())
                            .compareTo(PublicationPolicy.MINIMUM_CHROMA_PSNR) >= 0).isPresent();
        }

        boolean missesSize() {
            return evidence.candidateBytes() >= evidence.sourceBytes();
        }

        boolean missesQuality() {
            return qualityBelow(decision);
        }

        boolean passesQualityAlone() {
            return missesSize() && !missesQuality();
        }

        boolean passesSizeAlone() {
            return missesQuality() && !missesSize();
        }
    }

    private record Interval(int lower, int upper) {
        private int width() {
            return upper - lower;
        }
    }
}
