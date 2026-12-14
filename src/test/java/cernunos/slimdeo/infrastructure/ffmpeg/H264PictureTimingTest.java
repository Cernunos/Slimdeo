// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class H264PictureTimingTest {
    private static final String LOGGER = "[trace_headers @ 0x11] ";
    private static final String PREFIX = LOGGER + "[info] ";
    private static final String PARAMETERS = "Extradata\nSequence Parameter Set\nPicture Parameter Set\n";
    private static final String FIRST_PACKET = "Packet: 32 bytes, pts 2000, dts -1000, duration 1000.\n";
    private static final String SECOND_PACKET = "Packet: 18 bytes, pts 0, dts 0, duration 1000.\n";
    private static final String MARKER = """
            8     last_payload_type_byte       00000001 = 1
            16    last_payload_size_byte       00001001 = 9
            Picture Timing
            24    cpb_removal_delay    0000000000000000 = 0
            40    dpb_output_delay               000110 = 6
            46    pic_struct                       0000 = 0
            50    clock_timestamp_flag[0]             1 = 1
            51    ct_type                            00 = 0
            53    nuit_field_based_flag               1 = 1
            54    counting_type                   00011 = 3
            59    full_timestamp_flag                 0 = 0
            60    discontinuity_flag                  1 = 1
            61    cnt_dropped_flag                    0 = 0
            62    n_frames                     00000000 = 0
            70    seconds_flag                        0 = 0
            71    time_offset  000000000000000000000000 = 0
            95    bit_equal_to_one                    1 = 1
            96    rbsp_stop_one_bit                   1 = 1
            """;

    @Test
    void acceptsOneQualifiedMarkerPerPacketInDecodeOrder() throws IOException {
        var reordered = MARKER.replace("delay    0000000000000000 = 0", "delay    0000000000000010 = 2")
                .replace("000110 = 6", "000000 = 0");
        assertTrue(verified(PARAMETERS + FIRST_PACKET + MARKER + SECOND_PACKET + reordered, 2));
    }

    @Test
    void rejectsGenuineMidnightEvenAfterQualifiedMarkers() throws IOException {
        var midnight = MARKER.replace("full_timestamp_flag                 0 = 0",
                        "full_timestamp_flag                 1 = 1")
                .replace("70    seconds_flag                        0 = 0",
                        "70    seconds_value                   000000 = 0\n"
                                + "76    minutes_value                   000000 = 0\n"
                                + "82    hours_value                       00000 = 0");
        assertFalse(verified(PARAMETERS + FIRST_PACKET + MARKER + SECOND_PACKET + midnight, 2));
        var partial = MARKER.replace("seconds_flag                        0 = 0", "seconds_flag                        1 = 1");
        assertFalse(verified(PARAMETERS + FIRST_PACKET + MARKER + SECOND_PACKET + partial, 2));
    }

    @Test
    void rejectsAChangedClockOffsetOrFrameCount() throws IOException {
        var offset = MARKER.replace("000000000000000000000000 = 0", "000000000000000000000001 = 1");
        assertFalse(verified(PARAMETERS + FIRST_PACKET + offset, 1));
        var frameCount = MARKER.replace("n_frames                     00000000 = 0",
                "n_frames                     00000001 = 1");
        assertFalse(verified(PARAMETERS + FIRST_PACKET + frameCount, 1));
    }

    @Test
    void rejectsMissingDuplicateOrExtraneousPacketMarkers() throws IOException {
        assertFalse(verified(PARAMETERS + FIRST_PACKET + MARKER, 2));
        assertFalse(verified(PARAMETERS + FIRST_PACKET + SECOND_PACKET + MARKER, 2));
        assertFalse(verified(PARAMETERS + FIRST_PACKET + MARKER + MARKER, 1));
        assertFalse(verified(PARAMETERS + FIRST_PACKET + MARKER + "8 last_payload_type_byte 00000001 = 1\n", 1));
        assertFalse(verified(PARAMETERS + FIRST_PACKET + MARKER + SECOND_PACKET + MARKER, 1));
        assertFalse(verified(PARAMETERS + MARKER + FIRST_PACKET + MARKER, 1));
    }

    @Test
    void rejectsUnqualifiedParametersAndTruncatedTrace() throws IOException {
        assertFalse(verified(FIRST_PACKET + MARKER, 1));
        assertFalse(verified(PARAMETERS + FIRST_PACKET + "Sequence Parameter Set\n" + MARKER, 1));
        assertFalse(verified(PARAMETERS + FIRST_PACKET + MARKER.replace("00001001 = 9", "00001010 = 10"), 1));
        assertFalse(verified(PARAMETERS + FIRST_PACKET + MARKER.substring(0, MARKER.indexOf("time_offset")), 1));
        assertFalse(verified(PARAMETERS + FIRST_PACKET + MARKER + "x".repeat(1025), 1));
        assertFalse(verified(PARAMETERS, 0));
    }

    @Test
    void rejectsUnqualifiedSeiPayloadTypesEvenWithAnExactMarker() throws IOException {
        assertFalse(verified(PARAMETERS + FIRST_PACKET + MARKER
                + "8 last_payload_type_byte 10001001 = 137\n", 1));
        assertFalse(verified(PARAMETERS + FIRST_PACKET + MARKER
                + "8 ff_byte 11111111 = 255\n16 last_payload_type_byte 00000101 = 5\n", 1));
        assertTrue(verified(PARAMETERS + FIRST_PACKET + MARKER
                + "8 last_payload_type_byte 00000101 = 5\n16 ff_byte 11111111 = 255\n", 1));
    }

    @Test
    void rejectsBitstreamDiagnosticsOutsideTheKnownAvccExtension() throws IOException {
        var valid = PREFIX + String.join("\n" + PREFIX, (PARAMETERS + FIRST_PACKET + MARKER).lines().toList()) + "\n";
        assertTrue(verifiedReport("[filter_units @ 0x22] [warning] 4 bytes left at end of AVCC header.\n" + valid, 1));
        assertFalse(verifiedReport("[filter_units @ 0x22] [warning] 12 bytes left at end of AVCC header.\n" + valid, 1));
        assertFalse(verifiedReport(valid + LOGGER + "[warning] Invalid SEI payload.\n", 1));
    }

    private static boolean verified(String trace, long frameCount) throws IOException {
        String report = "Stream mapping:\n" + String.join("\n", trace.lines().map(line -> PREFIX + line).toList()) + "\n";
        return verifiedReport(report, frameCount);
    }

    private static boolean verifiedReport(String report, long frameCount) throws IOException {
        return H264PictureTiming.onlyDiscontinuousClockMarkers(
                new ByteArrayInputStream(report.getBytes(StandardCharsets.US_ASCII)), frameCount);
    }
}
