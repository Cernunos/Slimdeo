// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FfmpegCopiedAudioTest {
    private static final BigDecimal TICK = new BigDecimal("0.001");

    @Test
    void firstAacPacketMayOmitDurationButADeclaredDurationMustMeetTheSameNextPacket() throws IOException {
        var next = packet(Map.of("pts", "32", "duration", "32"));
        assertTrue(FfmpegCopiedAudio.firstPacketBoundaryMatches(packet(Map.of("pts", "0")), next, TICK, TICK));
        assertTrue(FfmpegCopiedAudio.firstPacketBoundaryMatches(
                packet(Map.of("pts", "0", "duration", "33")), next, TICK, TICK));
        assertFalse(FfmpegCopiedAudio.firstPacketBoundaryMatches(
                packet(Map.of("pts", "0", "duration", "36")), next, TICK, TICK));
        assertThrows(IOException.class, () -> FfmpegCopiedAudio.firstPacketBoundaryMatches(
                packet(Map.of("pts", "0", "duration", "0")), next, TICK, TICK));
    }

    @ParameterizedTest
    @CsvSource({"24000,true,false", "32000,true,true", "44100,true,true", "48000,true,true", "22050,false,false"})
    void analysisRetainsItsSampleRateEnvelope(String sampleRate, boolean copySupported, boolean analysisSupported) {
        var audio = new ProbeRows.Row("stream", Map.of("codec_name", "aac", "profile", "LC", "channels", "2",
                "channel_layout", "stereo", "sample_rate", sampleRate), Map.of(), Map.of(), List.of());

        assertEquals(copySupported, FfmpegCopiedAudio.isStereoAac(audio));
        assertEquals(analysisSupported, FfmpegCopiedAudio.isStereoAacForAnalysis(audio));
    }

    private static ProbeRows.Row packet(Map<String, String> fields) {
        return new ProbeRows.Row("packet", fields, Map.of(), Map.of(), List.of());
    }
}
