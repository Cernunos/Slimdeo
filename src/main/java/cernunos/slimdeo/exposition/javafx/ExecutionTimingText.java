// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import cernunos.slimdeo.application.batch.ExecutionTiming;

/** Renders only the shared projection; no local clock, extrapolation or diagnosis. */
final class ExecutionTimingText {
    private ExecutionTimingText() { }

    static String describe(Messages messages, String phase, Optional<ExecutionTiming> observation) {
        return describe(messages, phase, observation, true);
    }

    static String describePreparation(Messages messages, String phase, Optional<ExecutionTiming> observation) {
        return describe(messages, phase, observation, false);
    }

    private static String describe(Messages messages, String phase, Optional<ExecutionTiming> observation, boolean row) {
        if (observation.isEmpty()) {
            return phase;
        }
        var timing = observation.orElseThrow();
        String times = row ? messages.format("batch.progress.timing", clock(timing.stageElapsed()),
                clock(timing.rowElapsed()), clock(timing.batchElapsed()))
                : messages.format("batch.progress.preparationTiming", clock(timing.stageElapsed()), clock(timing.batchElapsed()));
        String activity = switch (timing.activity()) {
            case MEASURED -> messages.text("batch.progress.recentMeasurement");
            case UNMEASURED -> messages.text("batch.progress.unmeasured");
            case NO_RECENT_PROGRESS -> messages.format("batch.progress.noRecent", clock(timing.sinceChange()));
            case ENDED -> "";
        };
        String eta = timing.operationEta().map(value -> messages.format("batch.progress.estimatedOperation", clock(value)))
                .orElseGet(() -> messages.text("batch.progress.etaUnknown"));
        String pending = timing.pendingOperation().map(value -> " · " + messages.text(switch (value.kind()) {
            case FILE_METADATA -> "batch.progress.pendingMetadata";
            case FILE_OPEN -> "batch.progress.pendingOpen";
            case FILE_READ -> "batch.progress.pendingRead";
            case NATIVE_PROCESS -> "batch.progress.pendingNative";
        })).orElse("");
        return phase + "\n" + times + " · " + activity + pending + " · " + eta;
    }

    private static String clock(Duration duration) {
        return String.format(Locale.ROOT, "%d:%02d:%02d", duration.toHours(), duration.toMinutesPart(),
                duration.toSecondsPart());
    }
}
