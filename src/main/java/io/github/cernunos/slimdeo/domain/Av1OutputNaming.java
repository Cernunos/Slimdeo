// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.util.Optional;
import java.util.regex.Pattern;

/** Names that can be used as a single Matroska filename on Windows and Linux. */
public final class Av1OutputNaming {
    public static final String DEFAULT_SUFFIX = "-av1";

    private static final Pattern UNSAFE_CHARACTER = Pattern.compile("[<>:\"/\\\\|?*\\p{Cntrl}]");
    private static final Pattern RESERVED_NAME = Pattern.compile(
            "(?i)CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(?:COM|LPT)[1-9¹²³]");

    private Av1OutputNaming() {
    }

    public static boolean validSuffix(String suffix) {
        return suffix.codePointCount(0, suffix.length()) <= 40 && !UNSAFE_CHARACTER.matcher(suffix).find();
    }

    public static Optional<String> outputName(String sourceName, String suffix) {
        int extension = sourceName.lastIndexOf('.');
        String base = extension > 0 ? sourceName.substring(0, extension) : sourceName;
        String name = base + suffix + ".mkv";
        String firstPart = name.substring(0, name.indexOf('.')).stripTrailing();
        if (UNSAFE_CHARACTER.matcher(name).find() || RESERVED_NAME.matcher(firstPart).matches()) {
            return Optional.empty();
        }
        return Optional.of(name);
    }
}
