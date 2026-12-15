// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.conversion.ConversionStage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PendingBatchUpdatesTest {
    @Test
    void coalescesManyUpdatesAndRetainsTerminalRowsInOrder() {
        var pending = new PendingBatchUpdates();
        for (int i = 0; i < 100_000; i++) {
            pending.add(running(0, i / 100_000.0));
        }
        var terminal = new Update(0, State.PUBLISHED, Optional.empty(), Optional.empty(), Optional.empty());
        pending.add(terminal);
        pending.add(running(0, 0.1));
        var latest = running(1, 0.7);
        pending.add(running(1, 0.1));
        pending.add(latest);
        assertEquals(List.of(terminal, latest), pending.drain());
        assertTrue(pending.drain().isEmpty());
    }

    private static Update running(int row, double fraction) {
        return new Update(row, State.RUNNING, Optional.of(ConversionStage.ENCODING), Optional.empty(),
                Optional.empty(), OptionalDouble.of(fraction), OptionalInt.of(1));
    }
}
