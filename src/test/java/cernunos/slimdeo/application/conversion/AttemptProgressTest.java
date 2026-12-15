// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import cernunos.slimdeo.application.conversion.ConvertAv1.Progress;
import cernunos.slimdeo.application.conversion.EncoderInvocation.Encoder;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AttemptProgressTest {
    @Test
    void keepsTheObservedLaunchOnFrameAndVerificationSnapshotsButNotTheNextAttempt() throws Exception {
        var updates = new ArrayList<Progress>();
        var attempt = new AttemptProgress(1, 3, updates::add);
        var invocation = new EncoderInvocation(Encoder.SVT_AV1, OptionalInt.of(32));
        assertTrue(attempt.snapshot(ConversionStage.ENCODING).attemptDetails().orElseThrow().invocation().isEmpty());
        attempt.during(ConversionStage.ENCODING, () -> {
            EncoderObservation.launched(invocation);
            EncoderObservation.launched(invocation);
            attempt.frames(ConversionStage.ENCODING, 100).accept(50);
            return null;
        });
        assertEquals(2, updates.size());
        assertEquals(0.5, updates.getLast().fraction().orElseThrow());
        assertEquals(invocation, updates.getLast().attemptDetails().orElseThrow().invocation().orElseThrow());
        assertEquals(invocation, attempt.snapshot(ConversionStage.VERIFYING).attemptDetails().orElseThrow().invocation().orElseThrow());
        assertTrue(new AttemptProgress(2, 3, updates::add).snapshot(ConversionStage.ENCODING).attemptDetails().orElseThrow().invocation().isEmpty());
    }

    @Test
    void releasesLexicalObservationAfterFailure() {
        var updates = new ArrayList<EncoderInvocation>();
        var invocation = new EncoderInvocation(Encoder.LIBAOM_AV1, OptionalInt.of(24));
        assertThrows(IOException.class, () -> EncoderObservation.during(updates::add, () -> {
            EncoderObservation.launched(invocation);
            throw new IOException("test");
        }));
        assertFalse(EncoderObservation.active());
        EncoderObservation.launched(invocation);
        assertEquals(List.of(invocation), updates);
    }
}
