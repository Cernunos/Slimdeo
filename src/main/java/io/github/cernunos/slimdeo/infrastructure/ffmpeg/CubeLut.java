// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException.Reason;

/** Validates the normalized 3D CUBE dialect and emits the same RGB table in FFmpeg's syntax. */
final class CubeLut {
    private static final int MAX_DIMENSION = 65;
    private static final Pattern WHITE_SPACE = Pattern.compile("\\s+");
    private static final Pattern DECIMAL = Pattern.compile("[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?");

    private CubeLut() {
    }

    static byte[] canonicalize(byte[] bytes) throws UnsupportedSourceException {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException invalid) {
            throw invalidLut("The CUBE file must use UTF-8 text.");
        }
        if (text.startsWith("\ufeff")) {
            text = text.substring(1);
        }
        int dimension = 0;
        int entries = 0;
        var result = new StringBuilder(bytes.length);
        var lines = text.lines().iterator();
        while (lines.hasNext()) {
            String line = lines.next();
            int comment = line.indexOf('#');
            String data = (comment < 0 ? line : line.substring(0, comment)).strip();
            if (data.isEmpty()) {
                continue;
            }
            if (data.length() > 256) {
                throw invalidLut("A CUBE instruction exceeds the supported line length.");
            }
            String[] fields = WHITE_SPACE.split(data);
            switch (fields[0]) {
                case "TITLE" -> requireHeader(entries);
                case "LUT_3D_SIZE" -> {
                    requireHeader(entries);
                    if (dimension != 0) {
                        throw invalidLut("The CUBE file declares multiple tables.");
                    }
                    dimension = dimension(fields);
                    result.append("LUT_3D_SIZE ").append(dimension).append('\n');
                }
                case "DOMAIN_MIN", "DOMAIN_MAX" -> {
                    requireHeader(entries);
                    requireNormalizedDomain(fields);
                }
                case "LUT_3D_INPUT_RANGE" -> {
                    requireHeader(entries);
                    if (fields.length != 3 || decimal(fields[1]).signum() != 0
                            || decimal(fields[2]).compareTo(BigDecimal.ONE) != 0) {
                        throw invalidLut("The CUBE file must use a normalized RGB input domain from 0 to 1.");
                    }
                }
                default -> {
                    if (dimension == 0 || entries == dimension * dimension * dimension || fields.length != 3) {
                        throw invalidLut("The CUBE file must contain one complete three-dimensional RGB table.");
                    }
                    for (String value : fields) {
                        if (!Float.isFinite(decimal(value).floatValue())) {
                            throw invalidLut("The CUBE file contains an unrepresentable RGB value.");
                        }
                    }
                    result.append(String.join(" ", fields)).append('\n');
                    entries++;
                }
            }
        }
        if (dimension == 0 || entries != dimension * dimension * dimension) {
            throw invalidLut("The CUBE file must contain one complete three-dimensional RGB table.");
        }
        return result.toString().getBytes(StandardCharsets.US_ASCII);
    }

    private static void requireHeader(int entries) throws UnsupportedSourceException {
        if (entries != 0) {
            throw invalidLut("CUBE instructions must appear before the RGB table.");
        }
    }

    private static int dimension(String[] fields) throws UnsupportedSourceException {
        if (fields.length == 2 && fields[1].length() <= 2 && fields[1].chars().allMatch(Character::isDigit)) {
            int dimension = Integer.parseInt(fields[1]);
            if (dimension >= 2 && dimension <= MAX_DIMENSION) {
                return dimension;
            }
        }
        throw invalidLut("The three-dimensional CUBE size must be between 2 and " + MAX_DIMENSION + ".");
    }

    private static void requireNormalizedDomain(String[] fields) throws UnsupportedSourceException {
        if (fields.length != 4) {
            throw invalidLut("The CUBE domain must define three RGB coordinates.");
        }
        BigDecimal expected = fields[0].equals("DOMAIN_MIN") ? BigDecimal.ZERO : BigDecimal.ONE;
        for (int channel = 1; channel < fields.length; channel++) {
            if (decimal(fields[channel]).compareTo(expected) != 0) {
                throw invalidLut("The CUBE file must use a normalized RGB input domain from 0 to 1.");
            }
        }
    }

    private static BigDecimal decimal(String value) throws UnsupportedSourceException {
        if (value.length() <= 32 && DECIMAL.matcher(value).matches()) {
            try {
                return new BigDecimal(value);
            } catch (NumberFormatException invalid) {
                throw invalidLut("The CUBE file contains an invalid RGB value.");
            }
        }
        throw invalidLut("The CUBE file contains an invalid RGB value.");
    }

    private static UnsupportedSourceException invalidLut(String message) {
        return new UnsupportedSourceException(Reason.LUT_UNSUPPORTED, message);
    }
}
