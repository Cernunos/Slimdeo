// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;

/** Sums sequential file processing already measured in the batch results. */
public record BatchProcessingTime(int completed, int measured, Optional<Duration> elapsed) {
    public static BatchProcessingTime from(List<Update> updates) {
        int completed = 0;
        int measured = 0;
        Duration total = Duration.ZERO;
        for (var update : updates) {
            if (completed(update)) {
                completed++;
                var elapsed = update.result().flatMap(Av1ConversionResult::processingTime);
                if (elapsed.isPresent()) {
                    measured++;
                    total = total.plus(elapsed.orElseThrow());
                }
            }
        }
        return new BatchProcessingTime(completed, measured, measured == 0 ? Optional.empty() : Optional.of(total));
    }

    private static boolean completed(Update update) {
        return switch (update.state()) {
            case PUBLISHED, REJECTED, CONFLICT, FAILED -> true;
            case RUNNING, INTERRUPTED, NOT_RUN -> false;
        };
    }
}
