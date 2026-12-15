// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HevcConfigurationColorTest {
    private static final String CONFIGURATION = """
            Extradata
            Video Parameter Set
            Sequence Parameter Set
            224         video_full_range_flag                                       0 = 0
            225         colour_description_present_flag                             1 = 1
            226         colour_primaries                                     00000001 = 1
            234         transfer_characteristics                             00001101 = 13
            242         matrix_coefficients                                  00000001 = 1
            Picture Parameter Set
            """;

    @ParameterizedTest
    @ValueSource(strings = {"0x56156177dfc0", "000001B841946C40"})
    void acceptsTheConfigurationTraceAcrossNativeAddressFormats(String address) {
        String packetTrace = """
                Packet: 64 bytes, key frame, pts 0, dts 0, duration 2998.
                Sequence Parameter Set
                """;
        assertEquals(Optional.of(new Mp4ColorSignal(1, 13, 1, false)),
                HevcConfigurationColor.fromTrace(trace(address, CONFIGURATION + packetTrace)));
    }

    @Test
    void requiresAnUnambiguousConfigurationWithDeclaredColor() {
        assertEquals(Optional.empty(), HevcConfigurationColor.fromTrace(trace("0x4",
                CONFIGURATION + "Sequence Parameter Set\n")));
        assertEquals(Optional.empty(), HevcConfigurationColor.fromTrace(trace("0x4",
                CONFIGURATION.replace("colour_description_present_flag                             1 = 1",
                        "colour_description_present_flag                             0 = 0"))));
    }

    private static String trace(String address, String messages) {
        return messages.lines().map(message -> "[trace_headers @ " + address + "] [info] " + message)
                .collect(Collectors.joining("\r\n"));
    }
}
