// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Attempt;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Outcome;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Phase;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Reason;
import cernunos.slimdeo.domain.quality.PublicationDecision;

/** Selects informative measured failures without changing the publication decision. */
public final class CrfRejectionMeasurements {
    private static final Comparator<Measurement> BY_SCORE = Comparator.comparing(Measurement::vmaf).reversed();
    private static final Comparator<Measurement> BY_SIZE = Comparator.comparingLong(Measurement::candidateBytes);

    private CrfRejectionMeasurements() { }

    public enum Kind { SMALLER_BELOW_TARGET, TARGET_MET_NO_SAVING, BELOW_TARGET_NO_SAVING }

    public record Measurement(Kind kind, int crf, BigDecimal vmaf, long candidateBytes) { }

    public static List<Measurement> summarize(Av1ConversionResult result) {
        if (fromResult(result).isEmpty() || result.searchTrace().isEmpty()) {
            return List.of();
        }
        var best = new EnumMap<Kind, Measurement>(Kind.class);
        for (var attempt : result.searchTrace().orElseThrow().attempts()) {
            fromAttempt(result, attempt).ifPresent(value -> best.merge(value.kind(), value,
                    (previous, current) -> preferred(previous, current) ? previous : current));
        }
        return List.copyOf(best.values());
    }

    static Av1ConversionResult prefer(Av1ConversionResult previous, Av1ConversionResult current) {
        var failed = fromResult(current);
        if (previous == null || failed.isEmpty()) {
            return current;
        }
        return fromResult(previous).filter(best -> preferred(best, failed.orElseThrow())).isPresent()
                ? previous : current;
    }

    private static Optional<Measurement> fromResult(Av1ConversionResult result) {
        String decision = result.rejectionCode().orElse("");
        if (!decision.equals(PublicationDecision.BELOW_QUALITY_TARGET.name())
                && !decision.equals(PublicationDecision.NO_SIZE_GAIN.name())) {
            return Optional.empty();
        }
        return result.vmafScore().flatMap(score -> measurement(result, result.crf(), score, result.candidateBytes()));
    }

    private static Optional<Measurement> fromAttempt(Av1ConversionResult result, Attempt attempt) {
        if (attempt.phase() != Phase.FULL_FILE || attempt.reason() == Reason.VERIFICATION_FAILED) {
            return Optional.empty();
        }
        return attempt.vmaf().flatMap(score -> measurement(result, attempt.crf(), score, attempt.candidateBytes().orElse(0)))
                .filter(value -> agreesWithTrace(value.kind(), attempt));
    }

    private static Optional<Measurement> measurement(Av1ConversionResult result, int crf, BigDecimal score, long bytes) {
        if (result.sourceBytes() <= 0 || bytes <= 0 || score.signum() < 0 || score.compareTo(BigDecimal.valueOf(100)) > 0) {
            return Optional.empty();
        }
        boolean smaller = bytes < result.sourceBytes();
        boolean reachesTarget = score.compareTo(BigDecimal.valueOf(result.targetVmaf())) >= 0;
        if (smaller && reachesTarget) {
            return Optional.empty();
        }
        Kind kind = smaller ? Kind.SMALLER_BELOW_TARGET
                : reachesTarget ? Kind.TARGET_MET_NO_SAVING : Kind.BELOW_TARGET_NO_SAVING;
        return Optional.of(new Measurement(kind, crf, score, bytes));
    }

    private static boolean agreesWithTrace(Kind kind, Attempt attempt) {
        var quality = kind == Kind.TARGET_MET_NO_SAVING ? Outcome.MET : Outcome.MISSED;
        var size = kind == Kind.SMALLER_BELOW_TARGET ? Outcome.MET : Outcome.MISSED;
        return attempt.quality() == quality && attempt.size() == size;
    }

    private static boolean preferred(Measurement first, Measurement second) {
        int group = first.kind().compareTo(second.kind());
        if (group != 0) {
            return group < 0;
        }
        var order = first.kind() == Kind.SMALLER_BELOW_TARGET ? BY_SCORE.thenComparing(BY_SIZE)
                : BY_SIZE.thenComparing(BY_SCORE);
        return order.compare(first, second) <= 0;
    }
}
