// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Path;
import java.util.List;
import java.util.OptionalLong;

/** Snapshot produced by explicit analysis for the destinations in the draft plan. */
public record BatchWorkspaceReport(List<VolumeEstimate> volumes, int unavailableDestinations) {
    public BatchWorkspaceReport {
        volumes = List.copyOf(volumes);
    }

    public record VolumeEstimate(String name, Path directory, OptionalLong usableBytes, OptionalLong peakBytes,
                                 int coveredRows, int totalRows) { }
}
