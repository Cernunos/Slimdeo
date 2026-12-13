// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.util.Locale;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.batch.BatchWorkspaceReport.VolumeEstimate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchWorkspaceDialogTest {
    private final Messages messages = new Messages(Locale.ENGLISH);
    private final Path directory = Path.of("exports");

    @Test
    void showsThePeakFreeSpaceAndLimitedCoverageSeparately() {
        var partial = new VolumeEstimate("Volume", directory, OptionalLong.of(0), OptionalLong.of(1536), 1, 3);

        String details = BatchWorkspaceDialog.describe(messages, partial);

        assertTrue(details.contains("Estimated peak on disk  1.5 KiB"));
        assertTrue(details.contains("Free at analysis time  0 B"));
        assertTrue(details.contains("Rows covered  1/3"));
        assertTrue(details.contains(messages.text("analysis.disk.partial")));
    }

    @Test
    void doesNotTurnMissingSpaceAndPeakIntoZeroBytes() {
        var unavailable = new VolumeEstimate("Volume", directory, OptionalLong.empty(), OptionalLong.empty(), 0, 3);

        String details = BatchWorkspaceDialog.describe(messages, unavailable);

        assertTrue(details.contains("Rows covered  0/3"));
        assertTrue(details.contains(messages.text("analysis.disk.unavailable")));
        assertTrue(details.contains(messages.text("analysis.disk.freeUnavailable")));
        assertFalse(details.contains("  0 B"));
        assertFalse(details.contains(messages.text("analysis.disk.partial")));
    }
}
