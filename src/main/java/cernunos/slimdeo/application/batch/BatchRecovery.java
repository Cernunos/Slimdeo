// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.files.BatchFiles.OutputStatus;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.domain.batch.BatchPlan;

import static cernunos.slimdeo.application.batch.StoredRow.EXISTS;

/** Reconciles durable rows after interruption without changing publication rules. */
final class BatchRecovery {
    private static final Set<String> TOOL_CHECK_ISSUES = Set.of("FFMPEG_MISSING", "FFPROBE_MISSING", "SVT_AV1_MISSING",
            "VMAF_MISSING", "TOOL_CHECK_FAILED");
    private final ConvertAv1Batch converter;
    private final BatchFiles files;
    private final BatchReportActions actions;

    BatchRecovery(ConvertAv1Batch converter, BatchFiles files, BatchReportActions actions) {
        this.converter = converter;
        this.files = files;
        this.actions = actions;
    }

    StoredBatch recover(BatchStore.Locked locked, StoredBatch batch, boolean recheckTools)
            throws IOException, InterruptedException {
        return recover(locked, batch, recheckTools, ignored -> { });
    }

    StoredBatch recover(BatchStore.Locked locked, StoredBatch batch, boolean recheckTools,
                                Consumer<ReadProgress> read) throws IOException, InterruptedException {
        var rows = new ArrayList<>(batch.rows());
        boolean retryToolFailures = recheckTools && rows.stream().anyMatch(BatchRecovery::failedToolCheck)
                && converter.hasUsableTools();
        for (int index = 0; index < rows.size(); index++) {
            var stored = rows.get(index);
            var recovered = switch (stored.phase()) {
                case RUNNING -> stored.withoutOutcome(Phase.INTERRUPTED);
                case PREPARED -> reconcile(batch.plan().entries().get(index), stored, read);
                case FAILED -> retryToolFailures && failedToolCheck(stored)
                        ? stored.withoutOutcome(Phase.PENDING)
                        : stored;
                default -> stored;
            };
            if (!stored.equals(recovered)) {
                locked.saveRow(batch.id(), index, recovered);
                rows.set(index, recovered);
            }
        }
        return batch.withRows(rows);
    }

    private static boolean failedToolCheck(StoredRow row) {
        return row.phase() == Phase.FAILED && row.issue().filter(code -> TOOL_CHECK_ISSUES.contains(code)
                || ConversionFailure.fromIssue(code).filter(failure ->
                        failure.reason() == ConversionFailure.Reason.TOOL_CHECK_TIMEOUT).isPresent()).isPresent();
    }

    private StoredRow reconcile(BatchPlan.Entry entry, StoredRow prepared, Consumer<ReadProgress> read)
            throws IOException, InterruptedException {
        return switch (actions.inspectOutput(new BatchReportActions.Row(entry, prepared), read)) {
            case MATCHES -> new StoredRow(Phase.PUBLISHED, prepared.result(), prepared.sourceSha256(),
                    prepared.outputSha256(), Optional.empty()).withMediaDiagnostic(prepared.mediaDiagnostic());
            case MISSING -> files.inspectOutput(entry.outputRoot().orElseThrow(), entry.destination().orElseThrow())
                    == OutputStatus.AVAILABLE ? prepared.withoutOutcome(Phase.INTERRUPTED) : prepared;
            case REPLACED -> new StoredRow(Phase.CONFLICT, Optional.empty(), prepared.sourceSha256(), Optional.empty(),
                    Optional.of(EXISTS)).withMediaDiagnostic(prepared.mediaDiagnostic());
            case UNAVAILABLE -> prepared;
        };
    }
}
