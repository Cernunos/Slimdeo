// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.LinkedHashMap;
import java.util.List;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;

/** A bounded-by-plan-size mailbox for presentation, not an execution journal. One run has one terminal outcome per row. */
final class PendingBatchUpdates {
    private final LinkedHashMap<Integer, Update> rows = new LinkedHashMap<>();

    synchronized void add(Update update) {
        var previous = rows.get(update.index());
        // Never replace a pending terminal outcome with intermediate progress.
        if (previous != null && previous.state() != State.RUNNING && update.state() == State.RUNNING) {
            return;
        }
        rows.remove(update.index());
        rows.put(update.index(), update);
    }

    synchronized List<Update> drain() {
        var snapshot = List.copyOf(rows.values());
        rows.clear();
        return snapshot;
    }
}
