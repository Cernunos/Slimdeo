// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.util.Map;
import cernunos.slimdeo.application.files.ReadProgress;

/** Shared allowlist for anonymous execution and preparation receipts. */
final class DiagnosticObservationFields {
    private DiagnosticObservationFields() { }

    static void readFields(Map<String, Object> fields, ReadProgress read) {
        fields.put("read_purpose", read.purpose().name());
        fields.put("bytes", read.bytesRead());
        fields.put("total_bytes", read.expectedBytes());
        fields.put("read_elapsed_ms", read.elapsed().toMillis());
        if (read.bytesPerSecond().isPresent()) {
            fields.put("average_bps", Math.round(read.bytesPerSecond().getAsDouble()));
        }
    }

    static void timingFields(Map<String, Object> fields, ExecutionTiming timing, boolean row) {
        fields.put("batch_ms", timing.batchElapsed().toMillis());
        if (row) {
            fields.put("row_ms", timing.rowElapsed().toMillis());
        }
        fields.put("stage_ms", timing.stageElapsed().toMillis());
        fields.put("since_change_ms", timing.sinceChange().toMillis());
        fields.put("activity", timing.activity().name());
        timing.pendingOperation().ifPresent(pending -> {
            fields.put("pending_operation", pending.kind().name());
            fields.put("pending_ms", pending.elapsed().toMillis());
        });
        timing.operationEta().ifPresent(eta -> fields.put("operation_eta_ms", eta.toMillis()));
    }
}
