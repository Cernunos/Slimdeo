// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.util.EnumMap;
import java.util.Map;
import io.github.cernunos.slimdeo.application.Av1ConversionResult;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.Update;
import io.github.cernunos.slimdeo.application.DurableAv1Batch.Snapshot;

/** Counts recorded decisions and sums the measured savings of outputs confirmed to be present. */
record BatchReport(int total, Map<Outcome, Integer> counts, int measuredOutputs, double savedBytes) {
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
        int measured = 0;
        double saved = 0;
        for (var update : snapshot.updates()) {
            Outcome outcome = outcome(update);
            if (outcome != Outcome.INCOMPLETE) {
                counts.merge(outcome, 1, Integer::sum);
                complete++;
            }
            if (outcome == Outcome.SAVED && update.result().filter(BatchReport::hasMeasuredSavings).isPresent()) {
                var result = update.result().orElseThrow();
                measured++;
                saved += result.sourceBytes() - result.candidateBytes();
            }
        }
        counts.put(Outcome.INCOMPLETE, ready - complete);
        return new BatchReport(total, counts, measured, saved);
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

    private static boolean hasMeasuredSavings(Av1ConversionResult result) {
        return result.candidateBytes() > 0 && result.candidateBytes() < result.sourceBytes();
    }
}
