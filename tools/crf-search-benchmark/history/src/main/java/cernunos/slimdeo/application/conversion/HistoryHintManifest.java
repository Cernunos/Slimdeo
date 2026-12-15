// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Reads the bench's private source catalogue and capture order. */
final class HistoryHintManifest {
    private static final Pattern LABEL = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}");

    private HistoryHintManifest() { }

    record Source(String id, String group, Path path) { }

    static Map<Path, Source> sources(Path manifest) throws IOException {
        var sources = new HashMap<Path, Source>();
        var ids = new HashSet<String>();
        for (String[] row : rows(manifest, "id\tgroup\tpath\tprofile\tcohort", 5)) {
            if (!LABEL.matcher(row[0]).matches() || !LABEL.matcher(row[1]).matches() || row[2].isBlank()) {
                throw new IOException("Malformed source identity in the comparison manifest");
            }
            Path source = absolute(manifest.getParent().resolve(row[2]));
            if (!ids.add(row[0]) || sources.putIfAbsent(source, new Source(row[0], row[1], source)) != null) {
                throw new IOException("Duplicate source identity in the comparison manifest");
            }
        }
        return Map.copyOf(sources);
    }

    static Path absolute(Path path) {
        return path.toAbsolutePath().normalize();
    }

    static Map<String, Integer> captureOrder(Path chronology) throws IOException {
        var order = new HashMap<String, Integer>();
        for (String[] row : rows(chronology, "group\tcapture_order", 2)) {
            int position = Integer.parseInt(row[1]);
            if (!LABEL.matcher(row[0]).matches() || position < 0 || order.putIfAbsent(row[0], position) != null) {
                throw new IOException("Malformed group or capture order in the comparison chronology");
            }
        }
        return Map.copyOf(order);
    }

    private static List<String[]> rows(Path file, String header, int columns) throws IOException {
        var lines = Files.readAllLines(file);
        if (lines.size() < 2 || !header.equals(lines.getFirst())) {
            throw new IOException("Missing or malformed comparison manifest");
        }
        var rows = new ArrayList<String[]>(lines.size() - 1);
        for (String line : lines.subList(1, lines.size())) {
            String[] row = line.split("\t", -1);
            if (row.length != columns) {
                throw new IOException("Malformed comparison manifest row");
            }
            rows.add(row);
        }
        return rows;
    }
}
