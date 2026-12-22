// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recovery.Kind;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence;

/** Proposes at most two settings for a second recipe using the measured primary size boundary. */
final class RecoveryCrfSearch {
    private static final int TOTAL_FULL_TRIALS = 10;
    private static final Duration EXPENSIVE_TRIAL = Duration.ofMinutes(2);
    private static final double AIMING_FRACTION = 0.98;

    private RecoveryCrfSearch() { }

    record Point(int crf, long bytes) { }

    record Boundary(Point larger, Point smaller, long sourceBytes) {
        int seed(Kind kind, OptionalInt comparableCrf) {
            // Prefer a comparable, verified local result close to the estimated boundary for the current video.
            int estimated = boundedCrf(smaller.crf() + (kind == Kind.SVT_VISUAL ? 2 : -3));
            return comparableCrf.stream().filter(FullFileCrfSearch::supportsCrf)
                    .filter(crf -> Math.abs(crf - estimated) <= 2).findFirst().orElse(estimated);
        }

        OptionalInt next(int crf, PublicationDecision decision, PublicationEvidence evidence) {
            if (decision == PublicationDecision.NO_SIZE_GAIN) {
                var rate = Math.log(evidence.candidateBytes() / (AIMING_FRACTION * sourceBytes)) / logSizeChange();
                return different(crf, boundedCrf(crf + Math.clamp((int) Math.ceil(rate), 1, 2)));
            }
            if (decision == PublicationDecision.BELOW_QUALITY_TARGET
                    && evidence.candidateBytes() * Math.exp(logSizeChange()) < sourceBytes) {
                return different(crf, boundedCrf(crf - 1));
            }
            return OptionalInt.empty();
        }

        private double logSizeChange() {
            double change = Math.log((double) larger.bytes() / smaller.bytes()) / (smaller.crf() - larger.crf());
            return Math.clamp(change, 0.03, 0.30);
        }
    }

    static int remaining(int primaryTrials, Duration slowestPrimary) {
        int recipeBudget = slowestPrimary.compareTo(EXPENSIVE_TRIAL) >= 0 ? 1 : 2;
        return Math.max(0, Math.min(recipeBudget, TOTAL_FULL_TRIALS - primaryTrials));
    }

    static Optional<Boundary> sizeBoundary(List<Point> points, long sourceBytes) {
        if (sourceBytes <= 0) {
            return Optional.empty();
        }
        var sorted = points.stream().sorted(Comparator.comparingInt(Point::crf)).toList();
        Boundary closest = null;
        for (int i = 1; i < sorted.size(); i++) {
            var larger = sorted.get(i - 1);
            var smaller = sorted.get(i);
            if (larger.bytes() >= sourceBytes && smaller.bytes() < sourceBytes
                    && (closest == null || larger.bytes() - smaller.bytes() < closest.larger().bytes() - closest.smaller().bytes())) {
                closest = new Boundary(larger, smaller, sourceBytes);
            }
        }
        return Optional.ofNullable(closest);
    }

    private static OptionalInt different(int crf, int proposed) {
        return crf == proposed ? OptionalInt.empty() : OptionalInt.of(proposed);
    }

    private static int boundedCrf(int crf) {
        return Math.clamp(crf, 1, 63);
    }
}
