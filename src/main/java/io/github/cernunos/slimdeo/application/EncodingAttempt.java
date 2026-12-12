// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import io.github.cernunos.slimdeo.domain.ChromaMeasurement;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.CheckResult;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.MediaCheck;
import io.github.cernunos.slimdeo.domain.VmafMeasurement;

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
