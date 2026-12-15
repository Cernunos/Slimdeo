// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.ArrayList;
import java.util.List;
import cernunos.slimdeo.application.batch.BatchOutcome;
import cernunos.slimdeo.application.batch.BatchOutcome.Summary;
import cernunos.slimdeo.application.batch.BatchSavings;

/** Presentation labels for the already ordered application summaries. */
record BatchStatisticsRow(String name, Summary summary) {
    static List<BatchStatisticsRow> from(BatchOutcome report, Messages messages, BatchSavingsMessages text) {
        var rows = new ArrayList<BatchStatisticsRow>();
        rows.add(new BatchStatisticsRow(messages.text("batch.savings.total"), report.overall()));
        report.profiles().forEach(profile -> rows.add(new BatchStatisticsRow(text.profile(
                new BatchSavings.Profile(profile.codec(), profile.orientation(), profile.summary().savings())), profile.summary())));
        return List.copyOf(rows);
    }
}
