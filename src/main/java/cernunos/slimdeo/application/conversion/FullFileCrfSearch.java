// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.IntStream;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement;

/** Chooses the next full-file attempt from measurements. The publisher owns the retained file. */
final class FullFileCrfSearch {
    private static final int MIN_CRF = 1;
    private static final int MAX_CRF = 63;
    private static final int MAX_ADAPTIVE_ATTEMPTS = 4;
    private static final int NEAR_STEP = 2;
    private static final int WIDE_STEP = 5;
    private static final BigDecimal REFINEMENT_HEADROOM = new BigDecimal("0.25");
    private static final BigDecimal WIDE_STEP_DEFICIT = new BigDecimal("0.5");

    private final List<Integer> grid;
    private final QualityTarget target;
    private final boolean adaptive;
    private final int maximumAttempts;
    private final List<Trial> trials = new ArrayList<>();

    FullFileCrfSearch(List<Integer> grid, int startCrf, QualityTarget target, boolean adaptive) {
        this.grid = List.copyOf(grid);
        this.target = target;
        this.adaptive = adaptive;
        int first = grid.indexOf(startCrf);
        if (!adaptive && first < 0) {
            throw new IllegalArgumentException("The first CRF must belong to the configured grid.");
        }
        maximumAttempts = adaptive ? MAX_ADAPTIVE_ATTEMPTS : grid.size() - first;
    }

    int maximumAttempts() {
        return maximumAttempts;
    }

    /** Replays only observations the current search would have requested. */
    OptionalInt reuse(FullFileCrfSearch previousSearch, OptionalInt requested) {
        while (requested.isPresent()) {
            int crf = requested.getAsInt();
            var measured = previousSearch.trials.stream().filter(trial -> trial.crf() == crf).findFirst();
            if (measured.isEmpty()) {
                return requested;
            }
            Trial trial = measured.orElseThrow();
            requested = next(crf, trial.decision(), trial.evidence());
        }
        return requested;
    }

    OptionalInt next(int crf, PublicationDecision decision, PublicationEvidence evidence) {
        if (!adaptive) {
            return nextGridSetting(crf, decision);
        }
        if (!canExplore(decision)) {
            return OptionalInt.empty();
        }
        Trial current = new Trial(crf, decision, evidence);
        trials.add(current);
        if (trials.size() >= maximumAttempts) {
            return OptionalInt.empty();
        }
        return trials.stream()
                .filter(trial -> trial.decision() == PublicationDecision.ELIGIBLE)
                .min(Comparator.comparingLong(trial -> trial.evidence().candidateBytes()))
                .map(this::refine)
                .orElseGet(() -> approach(current));
    }

    private OptionalInt nextGridSetting(int crf, PublicationDecision decision) {
        int following = grid.indexOf(crf) + 1;
        return qualityBelow(decision) && following < grid.size()
                ? OptionalInt.of(grid.get(following)) : OptionalInt.empty();
    }

    private OptionalInt refine(Trial best) {
        if (qualityMargin(best.evidence()).compareTo(REFINEMENT_HEADROOM) <= 0) {
            return OptionalInt.empty();
        }
        int failed = failedQualityAbove(best.crf());
        int desired = failed <= MAX_CRF ? midpoint(best.crf(), failed) : best.crf() + NEAR_STEP;
        return closestUntested(best.crf() + 1, failed - 1, desired);
    }

    private OptionalInt approach(Trial current) {
        int crf = current.crf();
        if (current.decision() == PublicationDecision.NO_SIZE_GAIN) {
            int failed = failedQualityAbove(crf);
            int desired = failed <= MAX_CRF ? midpoint(crf, failed) : crf + WIDE_STEP;
            return closestUntested(crf + 1, failed - 1, desired);
        }
        int tooLarge = trials.stream()
                .filter(trial -> trial.decision() == PublicationDecision.NO_SIZE_GAIN && trial.crf() < crf)
                .mapToInt(Trial::crf).max().orElse(MIN_CRF - 1);
        int desired = tooLarge >= MIN_CRF ? midpoint(tooLarge, crf) : crf - qualityStep(current.evidence());
        return closestUntested(tooLarge + 1, crf - 1, desired);
    }

    private int failedQualityAbove(int crf) {
        return trials.stream()
                .filter(trial -> qualityBelow(trial.decision()) && trial.crf() > crf)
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

    private OptionalInt closestUntested(int lower, int upper, int desired) {
        return IntStream.rangeClosed(lower, upper)
                .filter(crf -> trials.stream().noneMatch(trial -> trial.crf() == crf))
                .boxed().min(Comparator.comparingInt(crf -> Math.abs(crf - desired)))
                .stream().mapToInt(Integer::intValue).findFirst();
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

    private record Trial(int crf, PublicationDecision decision, PublicationEvidence evidence) { }
}
