// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FfmpegAv1VerifierTest {
    private static final BigDecimal TICK = new BigDecimal("0.001");

    @Test
    void firstAacPacketMayOmitDurationButADeclaredDurationMustMeetTheSameNextPacket() throws IOException {
        var next = packet(Map.of("pts", "32", "duration", "32"));
        assertTrue(FfmpegAv1Verifier.firstPacketBoundaryMatches(packet(Map.of("pts", "0")), next, TICK, TICK));
        assertTrue(FfmpegAv1Verifier.firstPacketBoundaryMatches(
                packet(Map.of("pts", "0", "duration", "33")), next, TICK, TICK));
        assertFalse(FfmpegAv1Verifier.firstPacketBoundaryMatches(
                packet(Map.of("pts", "0", "duration", "36")), next, TICK, TICK));
        assertThrows(IOException.class, () -> FfmpegAv1Verifier.firstPacketBoundaryMatches(
                packet(Map.of("pts", "0", "duration", "0")), next, TICK, TICK));
    }

    private static ProbeRows.Row packet(Map<String, String> fields) {
        return new ProbeRows.Row("packet", fields, Map.of(), Map.of(), List.of());
    }
}
