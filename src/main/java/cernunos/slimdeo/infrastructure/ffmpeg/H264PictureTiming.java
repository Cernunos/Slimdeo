// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Interprets trace_headers syntax elements for one H.264 Picture Timing clock marker per packet. */
final class H264PictureTiming {
    private static final String TRACE_HEADERS = "[trace_headers @ ";
    private static final String FILTER_UNITS = "[filter_units @ ";
    private static final int MAX_LINE_BYTES = 1024;
    private static final Pattern SYNTAX = Pattern.compile("\\d+\\h+(\\S+)\\h+([01]+)\\h+=\\h+-?\\d+");
    private static final String PAYLOAD_TYPE_FIELD = "last_payload_type_byte";
    private static final String PICTURE_TIMING_TYPE = "00000001";
    // Buffering period, picture timing, encoder identification and recovery point.
    private static final Set<String> QUALIFIED_PAYLOAD_TYPES = Set.of("00000000", PICTURE_TIMING_TYPE, "00000101", "00000110");
    private static final Syntax EXTENDED_BYTE = new Syntax("ff_byte", "11111111");
    private static final List<Predicate<String>> QUALIFIED_PICTURE_TIMING = List.of(
            new Syntax("last_payload_size_byte", "00001001")::matches,
            "Picture Timing"::equals,
            new Syntax("cpb_removal_delay", 16)::matches,
            new Syntax("dpb_output_delay", 6)::matches,
            new Syntax("pic_struct", "0000")::matches,
            new Syntax("clock_timestamp_flag[0]", "1")::matches,
            new Syntax("ct_type", "00")::matches,
            new Syntax("nuit_field_based_flag", "1")::matches,
            new Syntax("counting_type", "00011")::matches,
            new Syntax("full_timestamp_flag", "0")::matches,
            new Syntax("discontinuity_flag", "1")::matches,
            new Syntax("cnt_dropped_flag", "0")::matches,
            new Syntax("n_frames", "00000000")::matches,
            new Syntax("seconds_flag", "0")::matches,
            new Syntax("time_offset", "000000000000000000000000")::matches,
            new Syntax("bit_equal_to_one", "1")::matches);

    private H264PictureTiming() { }

    static boolean onlyDiscontinuousClockMarkers(InputStream input, long expectedPackets) throws IOException {
        var trace = new Trace(expectedPackets);
        try (var stream = new BufferedInputStream(input, 16 * 1024)) {
            var bytes = new byte[MAX_LINE_BYTES];
            int length = 0;
            for (int value; (value = stream.read()) != -1; ) {
                if (value == '\n') {
                    if (!trace.accept(new String(bytes, 0, length, StandardCharsets.US_ASCII).stripTrailing())) {
                        stream.transferTo(OutputStream.nullOutputStream());
                        return false;
                    }
                    length = 0;
                } else if (length == bytes.length) {
                    stream.transferTo(OutputStream.nullOutputStream());
                    return false;
                } else {
                    bytes[length++] = (byte) value;
                }
            }
            return length == 0 && trace.complete();
        }
    }

    private record Syntax(String name, int width, String bits) {
        private Syntax(String name, String bits) {
            this(name, bits.length(), bits);
        }

        private Syntax(String name, int width) {
            this(name, width, "");
        }

        boolean matches(String line) {
            var fields = SYNTAX.matcher(line);
            return fields.matches() && name.equals(fields.group(1))
                    && fields.group(2).length() == width
                    && (bits.isEmpty() || bits.equals(fields.group(2)));
        }
    }

    private static final class Trace {
        private final long expectedPackets;
        private long packets;
        private String logger = "";
        private boolean sequenceParameters;
        private boolean marker;
        private int field = -1;
        private String previous = "";

        private Trace(long expectedPackets) {
            this.expectedPackets = expectedPackets;
        }

        boolean accept(String line) {
            if (line.startsWith(FILTER_UNITS)) {
                return acceptsFilterDiagnostic(line);
            }
            if (!line.startsWith(TRACE_HEADERS)) {
                return true;
            }
            int addressEnd = line.indexOf("] ", TRACE_HEADERS.length());
            int levelEnd = line.indexOf("] ", addressEnd + 2);
            if (addressEnd < 0 || levelEnd < 0) {
                return false;
            }
            String prefix = line.substring(0, addressEnd + 2);
            String level = line.substring(addressEnd + 2, levelEnd + 1);
            if (!"[info]".equals(level) && !"[debug]".equals(level) && !"[trace]".equals(level)) {
                return false;
            }
            String message = line.substring(levelEnd + 2);
            if ("Extradata".equals(message)) {
                if (!logger.isEmpty()) {
                    return false;
                }
                logger = prefix;
                return true;
            }
            if (!prefix.equals(logger)) {
                return false;
            }
            boolean accepted = acceptMessage(message);
            previous = message;
            return accepted;
        }

        private boolean acceptMessage(String message) {
            if (field >= 0) {
                return acceptPayloadField(message);
            }
            if (message.startsWith("Packet: ")) {
                return startPacket();
            }
            if (message.contains(PAYLOAD_TYPE_FIELD)) {
                return acceptPayloadType(message);
            }
            return switch (message) {
                case "Sequence Parameter Set" -> startSequenceParameters();
                case "Picture Timing" -> false;
                default -> true;
            };
        }

        private boolean acceptPayloadType(String message) {
            var fields = SYNTAX.matcher(message);
            if (!fields.matches() || !PAYLOAD_TYPE_FIELD.equals(fields.group(1)) || EXTENDED_BYTE.matches(previous)) {
                return false;
            }
            String type = fields.group(2);
            return PICTURE_TIMING_TYPE.equals(type) ? startPictureTiming() : QUALIFIED_PAYLOAD_TYPES.contains(type);
        }

        private boolean startSequenceParameters() {
            // The trace parser can interpret timing without slice headers when there is one SPS.
            if (sequenceParameters || packets != 0) {
                return false;
            }
            sequenceParameters = true;
            return true;
        }

        private boolean startPacket() {
            if (!sequenceParameters || packets == expectedPackets || (packets != 0 && !marker)) {
                return false;
            }
            packets++;
            marker = false;
            return true;
        }

        private boolean startPictureTiming() {
            if (packets == 0 || marker) {
                return false;
            }
            field = 0;
            return true;
        }

        private boolean acceptPayloadField(String message) {
            if (!QUALIFIED_PICTURE_TIMING.get(field++).test(message)) {
                return false;
            }
            if (field == QUALIFIED_PICTURE_TIMING.size()) {
                field = -1;
                marker = true;
            }
            return true;
        }

        boolean complete() {
            return packets == expectedPackets && marker && field == -1;
        }
    }

    private static boolean acceptsFilterDiagnostic(String line) {
        int addressEnd = line.indexOf("] ", FILTER_UNITS.length());
        if (addressEnd < 0) {
            return false;
        }
        String message = line.substring(addressEnd + 2);
        // The qualified High-profile avcC records end with four extension bytes after SPS/PPS.
        return message.startsWith("[debug] ") || message.startsWith("[trace] ") || message.startsWith("[info] ")
                || "[warning] 4 bytes left at end of AVCC header.".equals(message);
    }
}
