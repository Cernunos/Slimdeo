// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;
import io.github.cernunos.slimdeo.application.BatchHistory.Entry;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;

/** Filters historical decisions. Current file availability is evaluated when a report is opened. */
enum BatchHistoryFilter {
    ALL, SAVED, REJECTED, CONFLICT, FAILED, INCOMPLETE, BLOCKED;

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");

    boolean includes(Entry entry, String search) {
        String query = searchable(search.strip());
        return (this == ALL || count(entry) > 0) && (query.isEmpty()
                || entry.sourceNames().stream().map(BatchHistoryFilter::searchable).anyMatch(name -> name.contains(query)));
    }

    int count(Entry entry) {
        return switch (this) {
            case ALL -> entry.rowCount();
            case SAVED -> entry.count(Phase.PUBLISHED);
            case REJECTED -> entry.count(Phase.REJECTED);
            case CONFLICT -> entry.count(Phase.CONFLICT);
            case FAILED -> entry.count(Phase.FAILED);
            case INCOMPLETE -> entry.count(Phase.PENDING) + entry.count(Phase.RUNNING)
                    + entry.count(Phase.PREPARED) + entry.count(Phase.INTERRUPTED);
            case BLOCKED -> entry.count(Phase.BLOCKED);
        };
    }

    private static String searchable(String value) {
        return MARKS.matcher(Normalizer.normalize(value, Normalizer.Form.NFD)).replaceAll("").toLowerCase(Locale.ROOT);
    }
}
