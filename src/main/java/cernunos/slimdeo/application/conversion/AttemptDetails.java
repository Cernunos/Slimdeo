// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.util.Objects;
import java.util.Optional;

/** Upper bound of attempts in the current phase and last observed native launch for this attempt. */
public record AttemptDetails(int maximumAttempts, Optional<EncoderInvocation> invocation) {
    public AttemptDetails {
        Objects.requireNonNull(invocation);
        if (maximumAttempts < 1) {
            throw new IllegalArgumentException("At least one attempt is required");
        }
    }
}
