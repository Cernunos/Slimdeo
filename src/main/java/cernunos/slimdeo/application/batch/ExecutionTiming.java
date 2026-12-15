// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.time.Duration;
import java.util.Optional;

/** Current run wall-clock observations. An ETA applies only to the measured operation, never the whole batch. */
public record ExecutionTiming(Duration batchElapsed, Duration rowElapsed, Duration stageElapsed,
                              Duration sinceChange, Activity activity, Optional<Duration> operationEta,
                              boolean heartbeat) {
    public enum Activity { MEASURED, UNMEASURED, NO_RECENT_PROGRESS, ENDED }
}
