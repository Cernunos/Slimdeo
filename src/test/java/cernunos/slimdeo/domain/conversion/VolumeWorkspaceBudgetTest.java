// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.domain.conversion;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VolumeWorkspaceBudgetTest {
    @Test
    void includesEarlierPublishedOutputsInThePeakForTheNextRow() {
        var shortRetention = Optional.of(new WorkspaceForecast(100, 10));
        var longRetention = Optional.of(new WorkspaceForecast(80, 70));

        assertEquals(new VolumeWorkspaceBudget(2, 3, OptionalLong.of(100)),
                VolumeWorkspaceBudget.sequential(List.of(shortRetention, Optional.empty(), longRetention)));
        assertEquals(new VolumeWorkspaceBudget(2, 2, OptionalLong.of(170)),
                VolumeWorkspaceBudget.sequential(List.of(longRetention, shortRetention)));
    }

    @Test
    void aMissingForecastRemainsUnknownAndLongOverflowDoesNotWrap() {
        assertEquals(new VolumeWorkspaceBudget(0, 1, OptionalLong.empty()),
                VolumeWorkspaceBudget.sequential(List.of(Optional.empty())));
        var fullRange = Optional.of(new WorkspaceForecast(Long.MAX_VALUE, Long.MAX_VALUE));
        assertEquals(new VolumeWorkspaceBudget(1, 1, OptionalLong.of(Long.MAX_VALUE)),
                VolumeWorkspaceBudget.sequential(List.of(fullRange)));
        assertEquals(new VolumeWorkspaceBudget(2, 2, OptionalLong.empty()),
                VolumeWorkspaceBudget.sequential(List.of(fullRange, Optional.of(new WorkspaceForecast(1, 0)))));
        assertThrows(IllegalArgumentException.class, () -> new WorkspaceForecast(1, 2));
    }
}
