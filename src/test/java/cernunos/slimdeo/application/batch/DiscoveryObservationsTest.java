// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import cernunos.slimdeo.application.batch.RunPreparation.Phase;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class DiscoveryObservationsTest {
    @TempDir
    Path root;

    @Test
    void largeMixedTreeReportsRealCountsAndReusesInventoryWithoutAnotherScan() throws Exception {
        for (int folder = 0; folder < 64; folder++) {
            Path directory = Files.createDirectory(root.resolve("folder-" + folder));
            for (int file = 0; file < 160; file++) {
                Files.createFile(directory.resolve("file-" + file + (file % 10 == 0 ? ".mp4" : ".txt")));
            }
        }
        var planner = new PlanAv1Batch(new LocalBatchFiles());
        var request = new BatchRequest(List.of(), List.of(new BatchRequest.Folder(root, true)), Optional.empty(),
                false, "-av1");
        var events = new ArrayList<RunPreparation>();
        var result = planner.planObserved(request, Optional.empty(), events::add);
        var scan = events.stream().filter(event -> event.phase() == Phase.DISCOVERY_SCAN)
                .map(event -> (DiscoveryProgress.Scan) event.discovery().orElseThrow()).toList();
        assertEquals(65, scan.getLast().counts().directoriesVisited());
        assertEquals(10_240, scan.getLast().counts().filesVisited());
        assertEquals(1_024, scan.getLast().counts().videosFound());
        assertTrue(scan.stream().allMatch(progress -> progress.fraction().isEmpty()));
        assertTrue(events.size() < 2_000, "Updates must be coalesced, not emitted per file");
        assertEquals(1_024, result.plan().readyCount());
        assertEquals(planner.plan(request), result.plan());
        assertEquals(new DiscoveryProgress.Count(1_024, 1_024), lastCount(events, Phase.DISCOVERY_IDENTITIES));
        assertEquals(new DiscoveryProgress.Count(1_024, 1_024), lastCount(events, Phase.DISCOVERY_DESTINATIONS));
        events.clear();
        var reused = planner.planObserved(request, Optional.of(result.inventory()), events::add);
        assertSame(result.inventory(), reused.inventory());
        assertEquals(result.plan(), reused.plan());
        assertTrue(events.stream().noneMatch(event -> event.phase() == Phase.DISCOVERY_SCAN
                || event.phase() == Phase.DISCOVERY_IDENTITIES || event.phase() == Phase.DISCOVERY_PROOFS));
    }

    @Test
    void cancellationDuringContentProbeDoesNotReturnAnInventory() throws Exception {
        Path input = Files.createFile(root.resolve("unknown"));
        var calls = new AtomicInteger();
        var planner = new PlanAv1Batch(new LocalBatchFiles(), path -> {
            calls.incrementAndGet();
            throw new InterruptedException("Synthetic cancellation");
        });
        var request = new BatchRequest(List.of(input), List.of(), Optional.empty(), false, "-av1").withContentSearch(true);
        var events = new ArrayList<RunPreparation>();
        assertThrows(InterruptedException.class, () -> planner.planObserved(request, Optional.empty(), events::add));
        assertEquals(1, calls.get());
        assertTrue(events.stream().allMatch(event -> event.phase() == Phase.DISCOVERY_SELECTION));
        assertEquals(new DiscoveryProgress.Count(0, 1), lastCount(events, Phase.DISCOVERY_SELECTION));
    }

    private static DiscoveryProgress lastCount(List<RunPreparation> events, Phase phase) {
        return events.stream().filter(event -> event.phase() == phase).flatMap(event -> event.discovery().stream())
                .toList().getLast();
    }
}
