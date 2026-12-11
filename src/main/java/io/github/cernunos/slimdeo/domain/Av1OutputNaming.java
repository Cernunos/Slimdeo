// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Names that can be used as a single Matroska filename on Windows and Linux. */
public final class Av1OutputNaming {
    public static final String DEFAULT_SUFFIX = "-av1";

    private static final String SOURCE_TOKEN = "{nom}";
    private static final String CODEC_TOKEN = "{codec}";
    private static final String TARGET_TOKEN = "{cible}";
    private static final String INDEX_TOKEN = "{index}";
    public static final List<String> NAME_TOKENS = List.of(SOURCE_TOKEN, CODEC_TOKEN, TARGET_TOKEN, INDEX_TOKEN);

    private static final Pattern UNSAFE_CHARACTER = Pattern.compile("[<>:\"/\\\\|?*\\p{Cntrl}\\p{Cs}]");
    private static final Pattern RESERVED_NAME = Pattern.compile(
            "(?i)CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(?:COM|LPT)[1-9¹²³]");
    private static final Pattern TOKEN_OR_BRACE = Pattern.compile("\\{[^{}]*}|[{}]");
    private static final String EXTENSION = ".mkv";
    private static final int MAX_NAME_LENGTH = 255;

    private Av1OutputNaming() {
    }

    public static boolean validSuffix(String suffix) {
        return suffix.codePointCount(0, suffix.length()) <= 40 && !UNSAFE_CHARACTER.matcher(suffix).find();
    }

    public static Optional<String> outputName(String sourceName, String suffix) {
        return matroskaName(baseName(sourceName) + suffix);
    }

    public static Optional<Template> template(String value) {
        if (value.isBlank() || value.length() > MAX_NAME_LENGTH || UNSAFE_CHARACTER.matcher(value).find()) {
            return Optional.empty();
        }
        boolean recognizedTokens = TOKEN_OR_BRACE.matcher(value).results()
                .allMatch(match -> NAME_TOKENS.contains(match.group()));
        return recognizedTokens ? Optional.of(new Template(value)) : Optional.empty();
    }

    private static String baseName(String sourceName) {
        int extension = sourceName.lastIndexOf('.');
        return extension > 0 ? sourceName.substring(0, extension) : sourceName;
    }

    private static Optional<String> matroskaName(String base) {
        String name = base + EXTENSION;
        String firstPart = name.substring(0, name.indexOf('.')).stripTrailing();
        if (UNSAFE_CHARACTER.matcher(name).find() || RESERVED_NAME.matcher(firstPart).matches()) {
            return Optional.empty();
        }
        return Optional.of(name);
    }

    public static final class Template {
        private final String value;

        private Template(String value) {
            this.value = value;
        }

        public Optional<String> outputName(String sourceName, int targetVmaf, int index) {
            String base = TOKEN_OR_BRACE.matcher(value).replaceAll(match -> Matcher.quoteReplacement(
                    switch (match.group()) {
                        case SOURCE_TOKEN -> baseName(sourceName);
                        case CODEC_TOKEN -> "av1";
                        case TARGET_TOKEN -> Integer.toString(targetVmaf);
                        case INDEX_TOKEN -> Integer.toString(index);
                        default -> throw new IllegalStateException("Unrecognized output naming token");
                    }));
            String stripped = base.strip();
            if (stripped.isEmpty() || stripped.equals(".") || stripped.equals("..")
                    || base.length() > MAX_NAME_LENGTH - EXTENSION.length()) {
                return Optional.empty();
            }
            return matroskaName(base);
        }
    }
}
