// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import cernunos.slimdeo.application.inspection.MediaDiagnostic;
import cernunos.slimdeo.application.inspection.MediaDiagnostic.Field;

/** Supplemental row state. Readers without this codec can still load the lot. */
final class BatchMediaDiagnostics {
    private static final String TRACK_COUNT = "tracks";
    private static final String VIDEO_PREFIX = "video.";

    private BatchMediaDiagnostics() { }

    static void write(Properties data, String prefix, MediaDiagnostic diagnostic) {
        data.setProperty(prefix + TRACK_COUNT, Integer.toString(diagnostic.tracks().size()));
        writeFields(data, prefix + VIDEO_PREFIX, diagnostic.video());
        for (int index = 0; index < diagnostic.tracks().size(); index++) {
            writeFields(data, prefix + "track." + index + ".", diagnostic.tracks().get(index));
        }
    }

    static Optional<MediaDiagnostic> read(Properties data, String prefix) {
        String stored = data.getProperty(prefix + TRACK_COUNT);
        if (stored == null || !stored.matches("[0-9]{1,2}")) {
            return Optional.empty();
        }
        int count = Integer.parseInt(stored);
        if (count > MediaDiagnostic.MAX_TRACKS) {
            return Optional.empty();
        }

        var video = readFields(data, prefix + VIDEO_PREFIX);
        var tracks = new ArrayList<Map<Field, String>>(count);
        for (int index = 0; index < count; index++) {
            tracks.add(readFields(data, prefix + "track." + index + "."));
        }
        return Optional.of(new MediaDiagnostic(video, tracks));
    }

    private static void writeFields(Properties data, String prefix, Map<Field, String> fields) {
        fields.forEach((field, value) -> data.setProperty(prefix + key(field), value));
    }

    private static Map<Field, String> readFields(Properties data, String prefix) {
        var fields = new EnumMap<Field, String>(Field.class);
        for (Field field : Field.values()) {
            String value = data.getProperty(prefix + key(field));
            if (value != null && value.length() <= MediaDiagnostic.MAX_VALUE_LENGTH) {
                fields.put(field, value);
            }
        }
        return fields;
    }

    private static String key(Field field) {
        return field.name().toLowerCase(Locale.ROOT);
    }
}
