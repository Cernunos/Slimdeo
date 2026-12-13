// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.files;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;

/** Read-only snapshot. An omitted destination has no observable volume. */
@FunctionalInterface
public interface DestinationSpace {
    record Target(Path root, Path destination) { }

    /** The identity is local to one survey. Equal labels can refer to distinct volumes. */
    record Volume(int id, String name) { }

    record Observation(Volume volume, OptionalLong usableBytes) { }

    Map<Target, Observation> observe(List<Target> targets) throws InterruptedException;
}
