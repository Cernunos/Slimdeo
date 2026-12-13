// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.Serializable;
import java.util.regex.Pattern;

public record DetectedTrack(String type, String codec, String tag) implements Serializable {
    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9_][a-zA-Z0-9_-]{0,47}");
    private static final Pattern FOURCC = Pattern.compile("(?:[a-zA-Z0-9._+ -]|\\[[0-9]{1,3}\\]){4}");

    public DetectedTrack {
        type = recognized(type, NAME);
        codec = recognized(codec, NAME);
        tag = recognized(tag, FOURCC);
    }

    private static String recognized(String value, Pattern shape) {
        return value != null && shape.matcher(value).matches() ? value : "";
    }
}
