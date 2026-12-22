// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ChromaReport;
import cernunos.slimdeo.application.conversion.CrfSearchTrace;
import cernunos.slimdeo.application.conversion.PublicationReceipt;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.inspection.ColorTransferConflict;
import cernunos.slimdeo.application.inspection.ColorTransferConflict.Transfer;
import cernunos.slimdeo.application.inspection.MediaDiagnostic;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.batch.FileIdentity;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchDiagnosticReportTest {
    @TempDir
    Path directory;

    @Test
    void includesEveryDecisionWithoutSharingIdentifiersOrUntrustedValues() throws Exception {
        String secret = "private-name-f4r9s";
        var details = new VideoInfo.Details(secret, Optional.empty(), "progressive", "bt709", "bt709", "bt709",
                "tv", "1:1", new VideoInfo.DisplayData(List.of(), OptionalInt.empty(), List.of()), List.of(), 0);
        var sourceInfo = new VideoInfo("hevc", 1920, 1080, "yuv420p", Optional.empty(), 300, Optional.of(details));
        var conflict = new ColorTransferConflict(Transfer.BT709, Transfer.SRGB);
        var profile = MediaDiagnostic.from(sourceInfo.withColorTransferConflict(Optional.of(conflict)));
        var rejected = new StoredRow(Phase.REJECTED, Optional.empty(), Optional.of("a".repeat(64)), Optional.empty(),
                Optional.of("UNSUPPORTED_SOURCE_MP4_TRANSFER_CONFLICT")).withMediaDiagnostic(Optional.of(profile));
        var first = entry(secret + "-source.mp4", secret + "-output.mkv");
        var second = entry(secret + "-other.mp4", secret + "-other.mkv");
        var blocked = new Entry(directory.resolve(secret + "-blocked.mp4"), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.of(Problem.SOURCE_PROFILE_UNQUALIFIED));
        var trace = new CrfSearchTrace(CrfSearchTrace.Origin.HISTORY, List.of(
                new CrfSearchTrace.Attempt(CrfSearchTrace.Phase.FULL_FILE, 21, Optional.of(new BigDecimal("91.3")),
                        OptionalLong.of(100), CrfSearchTrace.Outcome.MISSED, CrfSearchTrace.Outcome.MET,
                        OptionalInt.empty(), CrfSearchTrace.Reason.BUDGET_EXHAUSTED, OptionalLong.of(301))),
                CrfSearchTrace.Reason.BUDGET_EXHAUSTED);
        var result = new Av1ConversionResult(second.destination().orElseThrow(), 95, 21, Optional.of(new BigDecimal("91.3")),
                300, 100, Optional.of(secret + "-reason"), false, Optional.empty(), Optional.of(secret + "-codec"),
                List.of(), Optional.empty(), Optional.empty(), Optional.of(trace));
        var rejectedCandidate = new StoredRow(Phase.REJECTED, Optional.of(result), Optional.empty(), Optional.empty(), Optional.empty());
        UUID id = UUID.randomUUID();
        var batch = new StoredBatch(id, 95, new BatchPlan(List.of(first, second, blocked)),
                List.of(rejected, rejectedCandidate, StoredRow.in(Phase.BLOCKED)));

        var report = BatchDiagnosticReport.capture(batch, new BatchReportActions(new LocalBatchFiles(), Optional.empty()),
                path -> { throw new AssertionError("Should not inspect rows without a verified legacy source"); });
        var rows = rows(report);

        assertEquals(3, rows.size());
        assertEquals(Map.of("stage", "source_verification", "code", "UNSUPPORTED_SOURCE_MP4_TRANSFER_CONFLICT"),
                object(rows.getFirst()).get("reason"));
        var source = object(object(rows.getFirst()).get("source"));
        assertEquals("CAPTURED_AT_PROCESSING", source.get("metadata_status"));
        var video = object(source.get("video"));
        assertEquals("hevc", video.get("codec"));
        assertEquals("bt709", video.get("container_color_transfer"));
        assertEquals("iec61966-2-1", video.get("bitstream_color_transfer"));
        assertEquals(Map.of("stage", "publication", "code", "UNKNOWN_PUBLICATION_REASON"),
                object(rows.get(1)).get("reason"));
        var exportedResult = object(object(rows.get(1)).get("result"));
        assertEquals(new BigDecimal("91.3"), exportedResult.get("vmaf"));
        assertEquals("RECORDED", exportedResult.get("search_trace_status"));
        assertEquals(Map.of("schema_version", 1, "origin", "HISTORY", "stop_reason", "BUDGET_EXHAUSTED",
                "attempts", List.of(Map.of("scope", "FULL_FILE", "crf", 21, "vmaf", new BigDecimal("91.3"),
                        "candidate_bytes", 100L, "quality", "MISSED", "size", "MET",
                        "reason", "BUDGET_EXHAUSTED", "elapsed_ms", 301L))), exportedResult.get("search_trace"));
        assertEquals(Map.of("stage", "plan", "code", "SOURCE_PROFILE_UNQUALIFIED"), object(rows.getLast()).get("reason"));
        String rendered = report.fields().toString();
        assertFalse(rendered.contains(secret));
        assertFalse(rendered.contains(directory.toString()));
        assertFalse(rendered.contains(id.toString()));
        assertFalse(rendered.contains("a".repeat(64)));
    }

    @Test
    void exportsTheMeasuredTradeoffsWithoutPromotingThemToProof() throws Exception {
        var entry = entry("private.mp4", "private.mkv");
        var smaller = new CrfSearchTrace.Attempt(CrfSearchTrace.Phase.FULL_FILE, 21,
                Optional.of(new BigDecimal("94.738727")), OptionalLong.of(280), CrfSearchTrace.Outcome.MISSED,
                CrfSearchTrace.Outcome.MET, OptionalInt.of(19), CrfSearchTrace.Reason.MEASURED_BRACKET,
                OptionalLong.empty());
        var oversized = new CrfSearchTrace.Attempt(CrfSearchTrace.Phase.FULL_FILE, 19,
                Optional.of(new BigDecimal("95.23972")), OptionalLong.of(350), CrfSearchTrace.Outcome.MET,
                CrfSearchTrace.Outcome.MISSED, OptionalInt.empty(), CrfSearchTrace.Reason.STOP_CONFLICTING_CONSTRAINTS,
                OptionalLong.empty());
        var trace = new CrfSearchTrace(CrfSearchTrace.Origin.HISTORY, List.of(smaller, oversized),
                CrfSearchTrace.Reason.STOP_CONFLICTING_CONSTRAINTS);
        var outcome = new Av1ConversionResult(entry.destination().orElseThrow(), 95, 21, smaller.vmaf(),
                300, 280, Optional.of(PublicationDecision.BELOW_QUALITY_TARGET.name()), false, Optional.empty(),
                Optional.empty(), List.of(), Optional.empty(), Optional.empty(), Optional.of(trace));
        var stored = new StoredRow(Phase.REJECTED, Optional.of(outcome), Optional.empty(), Optional.empty(), Optional.empty());
        var plan = new StoredBatch(UUID.randomUUID(), 95, new BatchPlan(List.of(entry)), List.of(stored));

        var report = BatchDiagnosticReport.capture(plan, new BatchReportActions(new LocalBatchFiles(), Optional.empty()),
                path -> { throw new AssertionError("Should not inspect rows without a verified legacy source"); });
        var result = object(object(rows(report).getFirst()).get("result"));

        assertEquals(21, result.get("crf"));
        assertEquals(280L, result.get("candidate_bytes"));
        assertEquals(List.of(
                Map.of("kind", "SMALLER_BELOW_TARGET", "crf", 21, "vmaf", smaller.vmaf().orElseThrow(), "candidate_bytes", 280L),
                Map.of("kind", "TARGET_MET_NO_SAVING", "crf", 19, "vmaf", oversized.vmaf().orElseThrow(), "candidate_bytes", 350L)),
                result.get("rejection_measurements"));
        assertFalse(result.containsKey("publication_receipt"));
        assertFalse(report.fields().toString().contains("private"));
    }

    @Test
    void reinspectsLegacyRowsOnlyWhenTheRecordedSourceStillMatches() throws Exception {
        var files = new LocalBatchFiles();
        var source = Files.writeString(directory.resolve("ancien résultat.mp4"), "témoin conservé");
        var output = directory.resolve("ancien résultat.mkv");
        var entry = new Entry(source, files.sourceIdentity(source), Optional.of(directory), Optional.of(output), Optional.empty());
        var refusal = new UnsupportedSourceException(UnsupportedSourceException.Reason.UNSUPPORTED_VIDEO_METADATA, "local details");
        var row = new StoredRow(Phase.REJECTED, Optional.empty(), Optional.of(files.sha256(source)), Optional.empty(),
                Optional.of(refusal.issueCode()));
        var batch = new StoredBatch(UUID.randomUUID(), 95, new BatchPlan(List.of(entry)), List.of(row));
        var inspected = new AtomicInteger();
        var actions = new BatchReportActions(files, Optional.empty());

        var before = BatchDiagnosticReport.capture(batch, actions, path -> {
            inspected.incrementAndGet();
            return new VideoInfo("h264", 1920, 1080, "yuv420p", Optional.of(Duration.ofSeconds(2)), 17);
        });
        assertEquals("VERIFIED_REINSPECTION", object(object(rows(before).getFirst()).get("source")).get("metadata_status"));
        assertEquals(1, inspected.get());
        Files.writeString(source, "source remplacée");
        var after = BatchDiagnosticReport.capture(batch, actions, path -> {
            throw new AssertionError("Reinspection would describe another source");
        });
        assertEquals("UNAVAILABLE", object(object(rows(after).getFirst()).get("source")).get("metadata_status"));
        assertTrue(after.fields().toString().contains(refusal.issueCode()));
        assertFalse(after.fields().toString().contains(source.getFileName().toString()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void exportsTheSameOutcomeAsBothSnapshotsAndRevalidatesChangedOutputs(boolean hasReceipt) throws Exception {
        var files = new LocalBatchFiles();
        var source = Files.writeString(directory.resolve("private-source.mp4"), "original data to preserve");
        var output = Files.writeString(directory.resolve("private-output.mkv"), "verified");
        var entry = new Entry(source, files.sourceIdentity(source), Optional.of(directory), Optional.of(output), Optional.empty());
        var result = new Av1ConversionResult(output, 95, 30, Optional.of(new BigDecimal("95.04")),
                Files.size(source), Files.size(output), Optional.empty(), false, Optional.empty(), Optional.empty(),
                List.of(), Optional.of(new ChromaReport(25, BigDecimal.valueOf(35), BigDecimal.valueOf(34), BigDecimal.valueOf(20))),
                hasReceipt ? Optional.of(receipt()) : Optional.empty());
        var row = new StoredRow(Phase.PUBLISHED, Optional.of(result), Optional.of(files.sha256(source)),
                Optional.of(files.sha256(output)), Optional.empty())
                .withMediaDiagnostic(Optional.of(new MediaDiagnostic(Map.of(MediaDiagnostic.Field.CODEC, "h264"), List.of())));
        var batch = new StoredBatch(UUID.randomUUID(), 95, new BatchPlan(List.of(entry)), List.of(row));
        var actions = new BatchReportActions(files, Optional.empty());
        var active = BatchSnapshotProjection.from(batch, true, actions);
        var history = BatchSnapshotProjection.from(batch, false, actions);
        var export = BatchDiagnosticReport.capture(batch, actions, path -> {
            throw new AssertionError("Rendering captured evidence must not inspect source");
        });

        assertEquals(active.outcome(), history.outcome());
        assertEquals(BatchOutcomeJson.describe(active.outcome()), export.fields().get("outcome"));
        assertEquals("MATCHES", object(rows(export).getFirst()).get("output_status"));
        assertEquals(1, active.outcome().overall().quality().targetMet());
        assertEquals(hasReceipt ? 1 : 0, active.outcome().overall().quality().proofComplete());
        assertEquals(hasReceipt ? 0 : 1, active.outcome().overall().quality().proofUnknown());
        assertEquals(1, active.outcome().overall().savings().measured());
        var exportedResult = object(object(rows(export).getFirst()).get("result"));
        assertEquals(hasReceipt ? "COMPLETE" : "UNKNOWN", exportedResult.get("publication_proof_status"));
        if (hasReceipt) {
            assertReceiptFields(exportedResult);
        } else {
            assertFalse(exportedResult.containsKey("publication_receipt"));
            assertEquals(new BigDecimal("95.04"), exportedResult.get("vmaf"));
            assertTrue(exportedResult.containsKey("chroma"));
        }

        Files.writeString(output, "external");
        var changed = BatchSnapshotProjection.from(batch, false, actions);
        var after = BatchDiagnosticReport.capture(batch, actions, path -> {
            throw new AssertionError("Rendering captured evidence must not inspect source");
        });
        assertEquals(BatchOutcomeJson.describe(changed.outcome()), after.fields().get("outcome"));
        assertEquals("REPLACED", object(rows(after).getFirst()).get("output_status"));
        assertEquals(exportedResult, object(object(rows(after).getFirst()).get("result")));
        assertEquals(active.outcome().overall().quality(), changed.outcome().overall().quality());
        assertEquals(0, changed.outcome().overall().savings().measured());
        assertFalse(after.fields().toString().contains(source.getFileName().toString()));
        assertFalse(after.fields().toString().contains(output.getFileName().toString()));
        assertFalse(after.fields().toString().contains(row.sourceSha256().orElseThrow()));
        assertFalse(after.fields().toString().contains(row.outputSha256().orElseThrow()));
        assertEquals("original data to preserve", Files.readString(source));
    }

    @Test
    void exportsTheDisplayedBatchWithItsRecordedProofsEvenWhenMediaAreOffline() throws Exception {
        var entries = new ArrayList<Entry>();
        var states = new ArrayList<StoredRow>();
        var updates = new ArrayList<Update>();
        for (int index = 0; index < 46; index++) {
            var entry = entry("offline-source-" + index + ".mp4", "offline-output-" + index + ".mkv");
            entries.add(entry);
            if (index < 20) {
                var result = publication(entry, "95.04");
                states.add(published(result));
                updates.add(new Update(index, State.PUBLISHED, Optional.empty(), Optional.of(result), Optional.empty(),
                        OptionalDouble.empty(), OptionalInt.empty(), Optional.of(PublishedOutputStatus.MATCHES)));
            } else {
                states.add(StoredRow.in(Phase.REJECTED));
                updates.add(new Update(index, State.REJECTED, Optional.empty(), Optional.empty(), Optional.empty()));
            }
        }
        var batch = new StoredBatch(UUID.randomUUID(), 95, new BatchPlan(entries), states);
        var displayed = new Snapshot(batch.id(), batch.plan(), 95, updates, false);

        var exported = BatchDiagnosticReport.captureDisplayed(batch, displayed);

        assertEquals("DISPLAYED_SNAPSHOT", exported.fields().get("output_status_basis"));
        assertEquals(46, rows(exported).size());
        assertEquals(BatchOutcomeJson.describe(displayed.outcome()), exported.fields().get("outcome"));
        assertEquals("MATCHES", object(rows(exported).getFirst()).get("output_status"));
        assertEquals("UNAVAILABLE", object(object(rows(exported).getFirst()).get("source")).get("metadata_status"));
        assertFalse(exported.fields().toString().contains("offline-source"));
    }

    @Test
    void doesNotCarryAnOutputStatusToADifferentPublicationOrBatch() throws Exception {
        var entry = entry("source.mp4", "output.mkv");
        var previous = publication(entry, "95.04");
        var batch = new StoredBatch(UUID.randomUUID(), 95, new BatchPlan(List.of(entry)),
                List.of(published(publication(entry, "96.05"))));
        var proved = new Update(0, State.PUBLISHED, Optional.empty(), Optional.of(previous), Optional.empty(),
                OptionalDouble.empty(), OptionalInt.empty(), Optional.of(PublishedOutputStatus.MATCHES));
        var displayed = new Snapshot(batch.id(), batch.plan(), 95, List.of(proved), false);
        var unrelated = new Snapshot(UUID.randomUUID(), batch.plan(), 95, List.of(proved), false);

        var exported = BatchDiagnosticReport.captureDisplayed(batch, displayed);

        var row = object(rows(exported).getFirst());
        var result = object(row.get("result"));
        assertFalse(row.containsKey("output_status"));
        assertEquals(new BigDecimal("96.05"), result.get("vmaf"));
        assertEquals("UNKNOWN", result.get("search_trace_status"));
        assertFalse(result.containsKey("search_trace"));
        assertEquals(BatchStoreException.Reason.CHANGED, assertThrows(BatchStoreException.class,
                () -> BatchDiagnosticReport.captureDisplayed(batch, unrelated)).reason());
    }

    private static StoredRow published(Av1ConversionResult result) {
        return new StoredRow(Phase.PUBLISHED, Optional.of(result), Optional.of("a".repeat(64)),
                Optional.of("b".repeat(64)), Optional.empty());
    }

    private static Av1ConversionResult publication(Entry entry, String score) {
        return new Av1ConversionResult(entry.destination().orElseThrow(), 95, 30, Optional.of(new BigDecimal(score)),
                300, 100, Optional.empty(), false, Optional.empty(), Optional.empty());
    }

    private static PublicationReceipt receipt() {
        return new PublicationReceipt("vmaf", "vmaf_v0.6.1", Coverage.FULL_FILE, 25, 25,
                Map.of(MediaCheck.READABILITY, CheckResult.PASSED, MediaCheck.DIMENSIONS, CheckResult.PASSED,
                        MediaCheck.TIMELINE, CheckResult.PASSED, MediaCheck.COLOR, CheckResult.PASSED,
                        MediaCheck.TRACKS, CheckResult.PASSED, MediaCheck.AUDIO_COPY, CheckResult.PASSED),
                new PublicationReceipt.Recipe(AudioMode.COPY, false, Optional.of("svt-av1-420-lp4-v1"), OptionalInt.of(8)));
    }

    private static void assertReceiptFields(Map<?, ?> result) {
        var receipt = object(result.get("publication_receipt"));
        assertEquals(1, receipt.get("schema_version"));
        assertEquals("full-file-vmaf-chroma-v1", receipt.get("policy"));
        assertEquals("vmaf_v0.6.1", receipt.get("vmaf_model_version"));
        assertEquals("FULL_FILE", receipt.get("scope"));
        assertEquals(25L, receipt.get("expected_frames"));
        assertEquals(25L, receipt.get("measured_frames"));
        assertEquals("PASSED", object(receipt.get("media_checks")).get("AUDIO_COPY"));
        assertEquals("PASSED", receipt.get("chroma_check"));
        assertEquals(Map.of("target_vmaf", 95, "crf", 30, "audio_mode", "COPY", "lut_applied", false,
                "encoder_recipe", "svt-av1-420-lp4-v1", "preset", 8), receipt.get("recipe"));
    }

    private Entry entry(String source, String output) {
        var path = directory.resolve(source);
        var identity = new FileIdentity(path, Optional.empty(), 300, Instant.EPOCH, Instant.EPOCH);
        return new Entry(path, Optional.of(identity), Optional.of(directory), Optional.of(directory.resolve(output)), Optional.empty());
    }

    private static List<?> rows(BatchDiagnosticReport report) {
        return (List<?>) report.fields().get("rows");
    }

    private static Map<?, ?> object(Object value) {
        return (Map<?, ?>) value;
    }
}
