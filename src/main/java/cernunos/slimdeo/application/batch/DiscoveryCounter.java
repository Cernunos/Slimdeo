// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.time.Duration;
import java.util.function.Consumer;

/** Reports actual work boundaries, with bounded intermediate updates even on slow media. */
final class DiscoveryCounter {
    private static final long INTERVAL = Duration.ofMillis(500).toNanos();
    private final RunPreparation phase;
    private final Consumer<RunPreparation> observations;
    private final long total;
    private long completed;
    private long lastReported;
    private long lastTime;

    DiscoveryCounter(RunPreparation.Phase phase, long total, Consumer<RunPreparation> observations) {
        this.phase = new RunPreparation(phase);
        this.total = total;
        this.observations = observations;
        report(System.nanoTime());
    }

    void advance() {
        completed++;
        long now = System.nanoTime();
        if (completed == total || completed - lastReported >= 64 || now - lastTime >= INTERVAL) {
            report(now);
        }
    }

    private void report(long now) {
        observations.accept(phase.discovering(new DiscoveryProgress.Count(completed, total)));
        lastReported = completed;
        lastTime = now;
    }
}
