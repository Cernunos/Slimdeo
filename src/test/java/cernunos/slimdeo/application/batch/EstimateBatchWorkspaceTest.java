// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import cernunos.slimdeo.application.files.DestinationSpace.Observation;
import cernunos.slimdeo.application.files.DestinationSpace.Target;
import cernunos.slimdeo.application.files.DestinationSpace.Volume;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.batch.FileIdentity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EstimateBatchWorkspaceTest {
    @Test
    void keepsDistinctVolumesWithEqualLabelsAndReportsUnobservableDestinations() throws Exception {
        var first = row("album/A");
        var second = row("album/B");
        var third = row("archive");
        var offline = row("offline");
        var unavailable = row("unavailable").withProblem(Problem.DESTINATION_UNAVAILABLE);
        var occupied = row("occupied").withProblem(Problem.DESTINATION_EXISTS);
        var plan = new BatchPlan(List.of(first, second, third, offline, unavailable, occupied));
        var volumeA = new Observation(new Volume(0, "ext4"), OptionalLong.of(4096));
        var volumeB = new Observation(new Volume(1, "ext4"), OptionalLong.empty());

        var result = EstimateBatchWorkspace.estimate(plan, List.of(), requested -> {
            assertEquals(List.of(target(first), target(second), target(third), target(offline)), requested);
            return Map.of(target(first), volumeA, target(second), volumeA, target(third), volumeB);
        });

        assertEquals(2, result.unavailableDestinations());
        assertEquals(List.of(
                new BatchWorkspaceReport.VolumeEstimate("ext4", Path.of("album/A"), OptionalLong.of(4096),
                        OptionalLong.empty(), 0, 2),
                new BatchWorkspaceReport.VolumeEstimate("ext4", Path.of("archive"), OptionalLong.empty(),
                        OptionalLong.empty(), 0, 1)), result.volumes());
    }

    @Test
    void propagatesCancellationFromReadOnlyVolumeObservation() {
        var plan = new BatchPlan(List.of(row("album")));
        assertThrows(InterruptedException.class, () -> EstimateBatchWorkspace.estimate(plan, List.of(), ignored -> {
            throw new InterruptedException("Volume observation cancelled");
        }));
    }

    private static Entry row(String directory) {
        var root = Path.of(directory);
        var source = root.resolve("source.mp4");
        return new Entry(source, Optional.of(new FileIdentity(source, Optional.empty(), 10, Instant.EPOCH, Instant.EPOCH)),
                Optional.of(root), Optional.of(root.resolve("source-av1.mkv")), Optional.empty());
    }

    private static Target target(Entry row) {
        return new Target(row.outputRoot().orElseThrow(), row.destination().orElseThrow());
    }
}
