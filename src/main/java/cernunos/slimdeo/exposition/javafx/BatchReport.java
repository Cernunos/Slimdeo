// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.EnumMap;
import java.util.Map;
import cernunos.slimdeo.application.batch.BatchProcessingTime;
import cernunos.slimdeo.application.batch.BatchSavings;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;

/** Combines the results, savings and processing time shown in the shared batch view. */
record BatchReport(int total, Map<Outcome, Integer> counts, BatchSavings savings, BatchProcessingTime processingTime) {
    enum Outcome { SAVED, MISSING, REPLACED, UNAVAILABLE, UNVERIFIED, REJECTED, CONFLICT, FAILED, INCOMPLETE, BLOCKED }

    BatchReport {
        counts = Map.copyOf(counts);
    }

    int count(Outcome outcome) {
        return counts.getOrDefault(outcome, 0);
    }

    static BatchReport from(Snapshot snapshot) {
        int total = snapshot.plan().entries().size();
        int ready = Math.toIntExact(snapshot.plan().readyCount());
        var counts = new EnumMap<Outcome, Integer>(Outcome.class);
        counts.put(Outcome.BLOCKED, total - ready);
        int complete = 0;
        for (var update : snapshot.updates()) {
            Outcome outcome = outcome(update);
            if (outcome != Outcome.INCOMPLETE) {
                counts.merge(outcome, 1, Integer::sum);
                complete++;
            }
        }
        counts.put(Outcome.INCOMPLETE, ready - complete);
        return new BatchReport(total, counts, snapshot.savings(), BatchProcessingTime.from(snapshot.updates()));
    }

    static Outcome outcome(Update update) {
        return switch (update.state()) {
            case PUBLISHED -> update.outputStatus().map(status -> switch (status) {
                case MATCHES -> Outcome.SAVED;
                case MISSING -> Outcome.MISSING;
                case REPLACED -> Outcome.REPLACED;
                case UNAVAILABLE -> Outcome.UNAVAILABLE;
            }).orElse(Outcome.UNVERIFIED);
            case REJECTED -> Outcome.REJECTED;
            case CONFLICT -> Outcome.CONFLICT;
            case FAILED -> Outcome.FAILED;
            case RUNNING, INTERRUPTED, NOT_RUN -> Outcome.INCOMPLETE;
        };
    }
}
