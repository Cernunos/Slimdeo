// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import io.github.cernunos.slimdeo.application.BatchHistory.Entry;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchHistoryFilterTest {
    @Test
    void searchesEveryVideoNameAndCombinesTheQueryWithHistoricalStatus() {
        var report = new Entry(UUID.randomUUID(), Instant.EPOCH, 97, List.of("Balade.mkv", "Été près du lac.mp4"),
                Map.of(Phase.REJECTED, 1, Phase.PUBLISHED, 1));

        assertTrue(BatchHistoryFilter.REJECTED.includes(report, " ETE PRES "));
        assertTrue(BatchHistoryFilter.SAVED.includes(report, "balade"));
        assertFalse(BatchHistoryFilter.CONFLICT.includes(report, "lac"));
        assertFalse(BatchHistoryFilter.ALL.includes(report, "autre"));
    }

    @Test
    void retainsAllUnfinishedPhasesInTheHistoricalFilter() {
        var report = new Entry(UUID.randomUUID(), Instant.EPOCH, 95, List.of("A", "B", "C", "D", "E"),
                Map.of(Phase.PENDING, 1, Phase.RUNNING, 1, Phase.INTERRUPTED, 1, Phase.PREPARED, 1, Phase.BLOCKED, 1));

        assertEquals(4, BatchHistoryFilter.INCOMPLETE.count(report));
        assertEquals(1, BatchHistoryFilter.BLOCKED.count(report));
        assertFalse(BatchHistoryFilter.SAVED.includes(report, ""));
    }
}
