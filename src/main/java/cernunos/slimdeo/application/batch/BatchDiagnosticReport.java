// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import cernunos.slimdeo.application.batch.BatchReportActions.Row;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.CrfRejectionMeasurements;
import cernunos.slimdeo.application.conversion.CrfSearchTrace;
import cernunos.slimdeo.application.conversion.PublicationReceipt;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.inspection.MediaDiagnostic;
import cernunos.slimdeo.application.inspection.MediaDiagnostic.Field;
import cernunos.slimdeo.application.inspection.VideoInspector;
import cernunos.slimdeo.domain.batch.FileIdentity;
import cernunos.slimdeo.domain.quality.PublicationDecision;

/** Projects the durably recorded batch into the shareable diagnostic schema. */
public final class BatchDiagnosticReport {
    private static final Set<String> AUDIO_CODECS = Set.of("aac", "flac", "opus", "vorbis", "mp3", "ac3", "eac3",
            "alac", "pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_f32le", "pcm_f64le", "pcm_s16be", "pcm_s24be",
            "pcm_s32be", "wmav2", "wmav1");

    private final Map<String, Object> fields;

    private BatchDiagnosticReport(Map<String, Object> fields) {
        this.fields = immutable(fields);
    }

    public Map<String, Object> fields() {
        return fields;
    }

    static BatchDiagnosticReport capture(StoredBatch batch, BatchReportActions actions, VideoInspector inspector)
            throws InterruptedException {
        return capture(batch, BatchSnapshotProjection.from(batch, false, actions),
                row -> inspectLegacy(row, actions, inspector), false);
    }

    static BatchDiagnosticReport captureDisplayed(StoredBatch batch, Snapshot displayed)
            throws BatchStoreException, InterruptedException {
        return capture(batch, BatchSnapshotProjection.fromDisplayed(batch, displayed), row -> Optional.empty(), true);
    }

    @FunctionalInterface
    private interface LegacyMetadata {
        Optional<MediaDiagnostic> inspect(Row row) throws InterruptedException;
    }

    private static BatchDiagnosticReport capture(StoredBatch batch, Snapshot snapshot, LegacyMetadata legacy,
                                                 boolean reuseDisplayedProof) throws InterruptedException {
        var outputs = new HashMap<Integer, PublishedOutputStatus>();
        snapshot.updates().forEach(update -> update.outputStatus().ifPresent(status -> outputs.put(update.index(), status)));
        var rows = new ArrayList<Map<String, Object>>(batch.rows().size());
        var totals = new LinkedHashMap<String, Long>();
        for (int index = 0; index < batch.rows().size(); index++) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Batch diagnostic export interrupted");
            }
            var row = BatchReportActions.rowAt(batch, index);
            rows.add(describeRow(batch, index, row, legacy, Optional.ofNullable(outputs.get(index))));
            totals.merge(row.state().phase().name(), 1L, Long::sum);
        }
        var report = new LinkedHashMap<String, Object>();
        report.put("format", "slimdeo-batch-diagnostic");
        report.put("schema_version", 1);
        if (reuseDisplayedProof) {
            report.put("output_status_basis", "DISPLAYED_SNAPSHOT");
        }
        report.put("application", application());
        report.put("row_count", rows.size());
        report.put("state_counts", immutable(totals));
        report.put("rows", List.copyOf(rows));
        report.put("outcome", BatchOutcomeJson.describe(snapshot.outcome()));
        return new BatchDiagnosticReport(report);
    }

    private static Map<String, String> application() {
        var values = new LinkedHashMap<String, String>();
        String version = System.getProperty("slimdeo.version", "");
        if (version.matches("[0-9]{1,3}(?:\\.[0-9]{1,3}){1,3}(?:-SNAPSHOT)?")) {
            values.put("version", version);
        }
        String revision = System.getProperty("slimdeo.source.revision", "");
        if (revision.matches("[0-9a-f]{40}|[0-9a-f]{64}")) {
            values.put("revision", revision);
        }
        return immutable(values);
    }

    private static Map<String, Object> describeRow(StoredBatch batch, int index, Row row, LegacyMetadata legacy,
                                                   Optional<PublishedOutputStatus> outputStatus) throws InterruptedException {
        var stored = row.state();
        var recipe = batch.recipeFor(index);
        var fields = new LinkedHashMap<String, Object>();
        fields.put("row", index + 1);
        fields.put("state", stored.phase().name());
        outputStatus.ifPresent(value -> fields.put("output_status", value.name()));
        reason(row).ifPresent(value -> fields.put("reason", value));
        var settings = new LinkedHashMap<String, Object>();
        settings.put("target_vmaf", recipe.targetVmaf());
        settings.put("audio_mode", recipe.audioMode().name());
        settings.put("lut_applied", recipe.videoTreatment().lut().isPresent());
        fields.put("settings", immutable(settings));
        fields.put("source", source(row, legacy));
        stored.result().ifPresent(result -> fields.put("result", result(result)));
        return immutable(fields);
    }

    private static Optional<Map<String, String>> reason(Row row) {
        if (row.state().issue().isPresent()) {
            // StoredRow validates the code against the application's known failure categories.
            return row.state().issue().map(code -> reason(UnsupportedSourceException.reasonForIssue(code).isPresent()
                    ? "source_verification" : "conversion", code));
        }
        var rejection = row.state().result().flatMap(Av1ConversionResult::rejectionCode);
        if (rejection.isPresent()) {
            return rejection.map(code -> reason("publication", publicationCode(code)));
        }
        return row.entry().problem().map(problem -> reason("plan", problem.name()));
    }

    private static Map<String, String> reason(String stage, String code) {
        var reason = new LinkedHashMap<String, String>();
        reason.put("stage", stage);
        reason.put("code", code);
        return immutable(reason);
    }

    private static String publicationCode(String code) {
        for (var decision : PublicationDecision.values()) {
            if (decision != PublicationDecision.ELIGIBLE && decision.name().equals(code)) {
                return decision.name();
            }
        }
        return "UNKNOWN_PUBLICATION_REASON";
    }

    private static Map<String, Object> source(Row row, LegacyMetadata legacy)
            throws InterruptedException {
        var fields = new LinkedHashMap<String, Object>();
        var captured = row.state().mediaDiagnostic();
        var inspected = captured.isPresent() ? captured : legacy.inspect(row);
        fields.put("metadata_status", captured.isPresent() ? "CAPTURED_AT_PROCESSING"
                : inspected.isPresent() ? "VERIFIED_REINSPECTION" : "UNAVAILABLE");
        row.entry().sourceIdentity().map(FileIdentity::sizeBytes).ifPresent(size -> fields.put("planned_size_bytes", size));
        inspected.ifPresent(profile -> {
            fields.put("video", mediaFields(profile.video()));
            fields.put("tracks", profile.tracks().stream().map(BatchDiagnosticReport::mediaFields).toList());
        });
        return immutable(fields);
    }

    private static Optional<MediaDiagnostic> inspectLegacy(Row row, BatchReportActions actions, VideoInspector inspector)
            throws InterruptedException {
        if (row.state().sourceSha256().isEmpty() || row.entry().sourceIdentity().isEmpty()
                || row.state().phase() == Phase.PENDING) {
            return Optional.empty();
        }
        try {
            var before = actions.verifiedSource(row);
            var info = inspector.inspect(before.canonicalPath());
            return before.equals(actions.verifiedSource(row)) ? Optional.of(MediaDiagnostic.from(info)) : Optional.empty();
        } catch (IOException | SecurityException unavailable) {
            return Optional.empty();
        }
    }

    private static Map<String, String> mediaFields(Map<Field, String> values) {
        var fields = new LinkedHashMap<String, String>();
        values.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                fields.put(entry.getKey().name().toLowerCase(Locale.ROOT), entry.getValue()));
        return immutable(fields);
    }

    private static Map<String, Object> result(Av1ConversionResult result) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("crf", result.crf());
        fields.put("source_bytes", result.sourceBytes());
        fields.put("candidate_bytes", result.candidateBytes());
        fields.put("cleanup_warning", result.cleanupWarning());
        result.vmafScore().ifPresent(score -> fields.put("vmaf", score));
        if (result.published()) {
            fields.put("publication_proof_status", result.publicationReceipt().isPresent() ? "COMPLETE" : "UNKNOWN");
        }
        result.publicationReceipt().ifPresent(receipt -> fields.put("publication_receipt", receipt(result, receipt)));
        fields.put("search_trace_status", result.searchTrace().isPresent() ? "RECORDED" : "UNKNOWN");
        result.searchTrace().ifPresent(trace -> fields.put("search_trace", describeSearchTrace(trace)));
        var rejectionMeasurements = CrfRejectionMeasurements.summarize(result);
        if (!rejectionMeasurements.isEmpty()) {
            fields.put("rejection_measurements", rejectionMeasurements.stream().map(measurement -> Map.of(
                    "kind", measurement.kind().name(), "crf", measurement.crf(), "vmaf", measurement.vmaf(),
                    "candidate_bytes", measurement.candidateBytes())).toList());
        }
        result.outputAudioCodec().filter(AUDIO_CODECS::contains).ifPresent(codec -> fields.put("output_audio_codec", codec));
        result.passage().ifPresent(passage -> fields.put("video_passage", Map.of(
                "vmaf_percentile_5", passage.percentile5(), "vmaf_worst", passage.worstScore(),
                "start_ms", milliseconds(passage.start()), "duration_ms", milliseconds(passage.duration()),
                "first_frame", passage.firstFrame(), "frame_count", passage.frameCount())));
        result.chroma().ifPresent(chroma -> fields.put("chroma", Map.of("frame_count", chroma.frameCount(),
                "min_cb_psnr", chroma.minimumCbPsnr(), "min_cr_psnr", chroma.minimumCrPsnr(),
                "required_psnr", chroma.minimumRequiredPsnr())));
        fields.put("stage_costs", result.costs().stream().map(cost -> {
            var stage = new LinkedHashMap<String, Object>();
            stage.put("stage", cost.step().name());
            stage.put("elapsed_ms", milliseconds(cost.elapsed()));
            cost.observedTemporaryBytes().ifPresent(bytes -> stage.put("peak_temporary_bytes", bytes));
            return immutable(stage);
        }).toList());
        return immutable(fields);
    }

    private static Map<String, Object> describeSearchTrace(CrfSearchTrace trace) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("schema_version", CrfSearchTrace.SCHEMA_VERSION);
        fields.put("origin", trace.origin().name());
        fields.put("stop_reason", trace.stopReason().name());
        fields.put("attempts", trace.attempts().stream().map(BatchDiagnosticReport::describeCrfAttempt).toList());
        return immutable(fields);
    }

    private static Map<String, Object> describeCrfAttempt(CrfSearchTrace.Attempt attempt) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("scope", attempt.phase().name());
        fields.put("crf", attempt.crf());
        attempt.encoderRecipe().ifPresent(recipe -> fields.put("encoder_recipe", recipe));
        attempt.vmaf().ifPresent(value -> fields.put("vmaf", value));
        attempt.candidateBytes().ifPresent(value -> fields.put("candidate_bytes", value));
        fields.put("quality", attempt.quality().name());
        fields.put("size", attempt.size().name());
        attempt.nextCrf().ifPresent(value -> fields.put("next_crf", value));
        fields.put("reason", attempt.reason().name());
        attempt.elapsedMillis().ifPresent(value -> fields.put("elapsed_ms", value));
        return immutable(fields);
    }

    private static Map<String, Object> receipt(Av1ConversionResult result, PublicationReceipt receipt) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("schema_version", PublicationReceipt.SCHEMA_VERSION);
        fields.put("policy", PublicationReceipt.POLICY_ID);
        fields.put("vmaf_model", receipt.modelName());
        fields.put("vmaf_model_version", receipt.modelVersion());
        fields.put("scope", receipt.coverage().name());
        fields.put("expected_frames", receipt.expectedFrames());
        fields.put("measured_frames", receipt.measuredFrames());
        var checks = new LinkedHashMap<String, String>();
        receipt.mediaChecks().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                checks.put(entry.getKey().name(), entry.getValue().name()));
        fields.put("media_checks", immutable(checks));
        fields.put("chroma_check", "PASSED");
        var recipe = new LinkedHashMap<String, Object>();
        recipe.put("target_vmaf", result.targetVmaf());
        recipe.put("crf", result.crf());
        recipe.put("audio_mode", receipt.recipe().audioMode().name());
        recipe.put("lut_applied", receipt.recipe().lutApplied());
        receipt.recipe().encoderRecipeId().ifPresent(id -> recipe.put("encoder_recipe", id));
        receipt.recipe().preset().ifPresent(preset -> recipe.put("preset", preset));
        fields.put("recipe", immutable(recipe));
        return immutable(fields);
    }

    private static BigDecimal milliseconds(Duration elapsed) {
        return BigDecimal.valueOf(elapsed.getSeconds()).movePointRight(3)
                .add(BigDecimal.valueOf(elapsed.getNano(), 6));
    }

    private static <K, V> Map<K, V> immutable(Map<K, V> fields) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }
}
