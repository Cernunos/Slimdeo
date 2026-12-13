// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Path;
import java.util.Set;

/** Observations from the bounded content-discovery pass. */
public record ContentDiscovery(boolean enabled, Set<Path> recognized, int probesStarted,
                               boolean limited, boolean unavailable) {
    static final ContentDiscovery OFF = new ContentDiscovery(false, Set.of(), 0, false, false);

    public ContentDiscovery {
        recognized = Set.copyOf(recognized);
    }
}
