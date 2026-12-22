// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

/** Anonymous observations of the search, distinct from the proof for the retained candidate. */
public record CrfSearchTrace(Origin origin, List<Attempt> attempts, Reason stopReason) {
    public static final int SCHEMA_VERSION = 1;
    // A validated recipe can contain all 63 CRFs and the adaptive path has a ten-trial ceiling.
    public static final int MAX_ATTEMPTS = 2 * 63 + 10;

    public CrfSearchTrace {
        Objects.requireNonNull(origin);
        Objects.requireNonNull(stopReason);
        attempts = List.copyOf(attempts);
        if (attempts.size() > MAX_ATTEMPTS) {
            throw new IllegalArgumentException("Too many CRF search observations");
        }
    }

    public enum Origin { EXCERPTS, HISTORY }

    public enum Phase { EXCERPTS, FULL_FILE }

    public enum Outcome { MET, MISSED, UNKNOWN }

    public enum Reason {
        SAMPLE_SEED, SAMPLE_BELOW_TARGET,
        QUALITY_SHORTFALL, SIZE_EXCESS, MEASURED_BRACKET, EXTRA_BRACKET_PROBE, NEAR_SIZE_BOUNDARY_PROBE,
        REFINE_ELIGIBLE, TARGET_MARGIN, BUDGET_EXHAUSTED, MEASURED_BRACKET_EXHAUSTED, NO_JUSTIFIED_NEXT_CRF,
        STOP_CONFLICTING_CONSTRAINTS, VERIFICATION_FAILED, RESTART_FROM_EXCERPTS, RECOVERY_RECIPE, RECOVERY_ENDED,
        WORKSPACE_FULL, LEGACY_ORDER, PUBLISHED
    }

    public record Attempt(Phase phase, int crf, Optional<BigDecimal> vmaf, OptionalLong candidateBytes,
                          Outcome quality, Outcome size, OptionalInt nextCrf, Reason reason,
                          OptionalLong elapsedMillis, Optional<String> encoderRecipe) {
        public Attempt {
            Objects.requireNonNull(phase);
            Objects.requireNonNull(vmaf);
            Objects.requireNonNull(candidateBytes);
            Objects.requireNonNull(quality);
            Objects.requireNonNull(size);
            Objects.requireNonNull(nextCrf);
            Objects.requireNonNull(reason);
            Objects.requireNonNull(elapsedMillis);
            Objects.requireNonNull(encoderRecipe);
            requireCrf(crf);
            nextCrf.ifPresent(CrfSearchTrace::requireCrf);
            vmaf.ifPresent(CrfSearchTrace::requireScore);
            if (candidateBytes.orElse(0) < 0 || elapsedMillis.orElse(0) < 0) {
                throw new IllegalArgumentException("Negative CRF search measurement");
            }
            if (encoderRecipe.filter(id -> !PublicationReceipt.Recipe.qualified(id)).isPresent()) {
                throw new IllegalArgumentException("Unrecognised encoder recipe");
            }
        }

        public Attempt(Phase phase, int crf, Optional<BigDecimal> vmaf, OptionalLong candidateBytes,
                       Outcome quality, Outcome size, OptionalInt nextCrf, Reason reason, OptionalLong elapsedMillis) {
            this(phase, crf, vmaf, candidateBytes, quality, size, nextCrf, reason, elapsedMillis, Optional.empty());
        }
    }

    private static void requireCrf(int crf) {
        if (crf < 1 || crf > 63) {
            throw new IllegalArgumentException("CRF is out of range");
        }
    }

    private static void requireScore(BigDecimal score) {
        if (score.signum() < 0 || score.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("VMAF is out of range");
        }
    }
}
