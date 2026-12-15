// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** Reads the VUI of a single HEVC SPS in FFmpeg's configuration trace. */
final class HevcConfigurationColor {
    // The address is printed by the native C runtime and its notation differs by platform.
    private static final Pattern TRACE = Pattern.compile("^\\[trace_headers @ [^\\]]+] \\[info] (.*)$");
    private static final Pattern FIELD = Pattern.compile("\\s*\\d+\\h+("
            + "(?:video_full_range|colour_description_present)_flag|colour_primaries|transfer_characteristics|matrix_coefficients"
            + ")\\h+([01]{1,8})\\h+=\\h+\\d+");

    private HevcConfigurationColor() { }

    static Optional<Mp4ColorSignal> fromTrace(String diagnostics) {
        var messages = diagnostics.lines().map(TRACE::matcher).filter(match -> match.matches())
                .map(match -> match.group(1)).dropWhile(message -> !"Extradata".equals(message))
                .takeWhile(message -> !message.startsWith("Packet:")).toList();
        int sequence = messages.indexOf("Sequence Parameter Set");
        if (sequence < 0 || sequence != messages.lastIndexOf("Sequence Parameter Set")) {
            return Optional.empty();
        }
        var fields = messages.stream().skip(sequence + 1L).takeWhile(message -> !message.endsWith("Parameter Set"))
                .map(FIELD::matcher).filter(match -> match.matches()).toList();
        var values = new HashMap<String, Integer>();
        for (var field : fields) {
            if (values.putIfAbsent(field.group(1), Integer.parseInt(field.group(2), 2)) != null) {
                return Optional.empty();
            }
        }
        return declaredSignal(values);
    }

    private static Optional<Mp4ColorSignal> declaredSignal(Map<String, Integer> values) {
        int range = values.getOrDefault("video_full_range_flag", -1);
        if (values.size() != 5 || values.get("colour_description_present_flag") != 1 || range < 0 || range > 1) {
            return Optional.empty();
        }
        return Optional.of(new Mp4ColorSignal(values.get("colour_primaries"), values.get("transfer_characteristics"),
                values.get("matrix_coefficients"), range == 1));
    }
}
