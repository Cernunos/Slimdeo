// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.time.Duration;
import java.util.Optional;
import cernunos.slimdeo.application.execution.WorkerWait.Pending;

/** Current run wall-clock observations. An ETA applies only to the measured operation, never the whole batch. */
public record ExecutionTiming(Duration batchElapsed, Duration rowElapsed, Duration stageElapsed,
                              Duration sinceChange, Activity activity, Optional<Duration> operationEta,
                              boolean heartbeat, Optional<Pending> pendingOperation) {
    public ExecutionTiming {
        if (pendingOperation.isPresent() && (!heartbeat || activity != Activity.NO_RECENT_PROGRESS)) {
            throw new IllegalArgumentException("Pending operation requires an inactivity heartbeat");
        }
    }

    public ExecutionTiming(Duration batchElapsed, Duration rowElapsed, Duration stageElapsed,
                           Duration sinceChange, Activity activity, Optional<Duration> operationEta, boolean heartbeat) {
        this(batchElapsed, rowElapsed, stageElapsed, sinceChange, activity, operationEta, heartbeat, Optional.empty());
    }

    public enum Activity { MEASURED, UNMEASURED, NO_RECENT_PROGRESS, ENDED }
}
