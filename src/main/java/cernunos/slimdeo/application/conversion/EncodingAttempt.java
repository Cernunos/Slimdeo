// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement;

/** Evidence for one recipe on excerpts or on the full video. Eligibility is distinct from publication. */
public record EncodingAttempt(VmafMeasurement.Coverage scope, int crf, OptionalInt preset, Duration elapsed,
                              Outcome outcome, Optional<String> outcomeCode, Optional<BigDecimal> vmafScore,
                              Optional<VmafMeasurement> measurement, OptionalLong sourceBytes,
                              OptionalLong candidateBytes, Map<MediaCheck, CheckResult> mediaChecks,
                              Optional<String> recipeId, OptionalLong expectedFrameCount,
                              Optional<ChromaMeasurement> chroma) {
    public enum Outcome { PASSED, REJECTED, FAILED, INTERRUPTED }

    public EncodingAttempt {
        mediaChecks = Map.copyOf(mediaChecks);
    }

    public EncodingAttempt(VmafMeasurement.Coverage scope, int crf, OptionalInt preset, Duration elapsed,
                           Outcome outcome, Optional<String> outcomeCode, Optional<BigDecimal> vmafScore,
                           Optional<VmafMeasurement> measurement, OptionalLong sourceBytes,
                           OptionalLong candidateBytes, Map<MediaCheck, CheckResult> mediaChecks) {
        this(scope, crf, preset, elapsed, outcome, outcomeCode, vmafScore, measurement, sourceBytes, candidateBytes,
                mediaChecks, Optional.empty());
    }

    public EncodingAttempt(VmafMeasurement.Coverage scope, int crf, OptionalInt preset, Duration elapsed,
                           Outcome outcome, Optional<String> outcomeCode, Optional<BigDecimal> vmafScore,
                           Optional<VmafMeasurement> measurement, OptionalLong sourceBytes,
                           OptionalLong candidateBytes, Map<MediaCheck, CheckResult> mediaChecks,
                           Optional<String> recipeId) {
        this(scope, crf, preset, elapsed, outcome, outcomeCode, vmafScore, measurement, sourceBytes, candidateBytes,
                mediaChecks, recipeId, OptionalLong.empty(), Optional.empty());
    }
}
