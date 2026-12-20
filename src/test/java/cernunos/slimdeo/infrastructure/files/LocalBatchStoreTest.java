// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import cernunos.slimdeo.application.batch.BatchStoreException;
import cernunos.slimdeo.application.batch.BatchStoreException.Reason;
import cernunos.slimdeo.application.batch.PublishedOutputs.Proof;
import cernunos.slimdeo.application.batch.StoredBatch;
import cernunos.slimdeo.application.batch.StoredRow;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ChromaReport;
import cernunos.slimdeo.application.conversion.EncodingAttempt;
import cernunos.slimdeo.application.conversion.EncodingAttempt.Outcome;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.conversion.PassageReport;
import cernunos.slimdeo.application.conversion.PublicationReceipt;
import cernunos.slimdeo.application.history.AttemptHistory.ProofPolicy;
import cernunos.slimdeo.application.history.StoredAttempt;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.batch.FileIdentity;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalBatchStoreTest {
    private static final Instant RECORDED_AT = Instant.parse("2026-07-14T11:24:37.418Z");
    private static final String SOURCE_HASH = "b".repeat(64);
    private static final String OUTPUT_HASH = "d".repeat(64);

    @TempDir
    Path directory;

    @Test
    void reopensTheApprovedPlanAndAppliesTheLastAtomicRowUpdate() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        var prepared = verifiedRow(batch, Phase.PREPARED);
        var published = verifiedRow(batch, Phase.PUBLISHED);

        try (var locked = store.open()) {
            assertTrue(locked.load().isEmpty());
            locked.replace(batch);
            locked.saveRow(batch.id(), 0, prepared);
        }
        try (var locked = new LocalBatchStore(state()).open()) {
            assertEquals(new StoredBatch(batch.id(), 97, batch.plan(), List.of(prepared, emptyRow(Phase.BLOCKED))),
                    locked.load().orElseThrow());
            locked.saveRow(batch.id(), 0, published);
        }
        try (var locked = store.open()) {
            assertEquals(new StoredBatch(batch.id(), 97, batch.plan(), List.of(published, emptyRow(Phase.BLOCKED))),
                    locked.load().orElseThrow());
            assertFalse(locked.load().orElseThrow().resumable());
        }
        assertFalse(Files.exists(batch.plan().entries().getFirst().source()));
        assertFalse(Files.exists(batch.plan().entries().getFirst().destination().orElseThrow()));
    }

    @Test
    void persistsSourceDownloadDiagnosticsWithCompatibleBlockedAndFailedCodes() throws IOException {
        var previous = batch();
        var blocked = previous.plan().entries().getLast().withProblem(Problem.SOURCE_DOWNLOAD_REQUIRED);
        var plan = new BatchPlan(List.of(previous.plan().entries().getFirst(), blocked));
        var failed = new StoredRow(Phase.FAILED, Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of("SOURCE_DOWNLOAD_REQUIRED"));
        var batch = new StoredBatch(previous.id(), previous.targetVmaf(), plan, List.of(failed, emptyRow(Phase.BLOCKED)));
        var snapshot = new BatchStateCodec.Snapshot(UUID.randomUUID(), batch);
        var data = BatchStateCodec.encodeSnapshot(snapshot);
        var rowId = batch.rowIds().getFirst();
        var overlay = BatchStateCodec.encodeRow(batch.id(), 0, rowId, failed);

        assertEquals(snapshot, BatchStateCodec.decodeSnapshot(data));
        assertEquals(failed, BatchStateCodec.decodeRow(overlay, batch.id(), 0, rowId));
        assertEquals("SOURCE_UNAVAILABLE", data.getProperty("1.entry.problem"));
        assertEquals("SOURCE_CHANGED", data.getProperty("0.row.issue"));
        assertEquals("SOURCE_CHANGED", overlay.getProperty("row.issue"));

        data.remove("1.entry.problem.sourceDownloadRequired");
        data.remove("0.row.issue.sourceDownloadRequired");
        overlay.remove("row.issue.sourceDownloadRequired");
        var legacy = BatchStateCodec.decodeSnapshot(data).batch();
        assertEquals(Problem.SOURCE_UNAVAILABLE, legacy.plan().entries().getLast().problem().orElseThrow());
        assertEquals(Phase.FAILED, legacy.rows().getFirst().phase());
        assertEquals(Optional.of("SOURCE_CHANGED"), legacy.rows().getFirst().issue());
        assertEquals(legacy.rows().getFirst(), BatchStateCodec.decodeRow(overlay, batch.id(), 0, rowId));
    }

    @ParameterizedTest
    @CsvSource({"svt-av1-420-lp4-v1, 8", "svt-av1-420-lp2-encoded-presentation-v2-pixel, 6"})
    void persistsTheVersionedPublicationReceiptInSnapshotsAndRowOverlays(String recipeId, int preset) throws IOException {
        var pending = batch();
        var result = new Av1ConversionResult(pending.plan().entries().getFirst().destination().orElseThrow(),
                pending.targetVmaf(), 38, Optional.of(new BigDecimal("98.51")), 5000, 3400, Optional.empty(), false,
                Optional.empty(), Optional.of("aac"), List.of(),
                Optional.of(new ChromaReport(80, BigDecimal.valueOf(33), BigDecimal.valueOf(37), BigDecimal.valueOf(20))),
                Optional.of(receipt(recipeId, preset)));
        var row = new StoredRow(Phase.PREPARED, Optional.of(result), Optional.of(SOURCE_HASH), Optional.of(OUTPUT_HASH),
                Optional.empty());
        var batch = pending.withRows(List.of(row, pending.rows().getLast()));
        var snapshot = new BatchStateCodec.Snapshot(UUID.randomUUID(), batch);
        var properties = BatchStateCodec.encodeSnapshot(snapshot);
        var rowId = batch.rowIds().getFirst();
        var overlay = BatchStateCodec.encodeRow(batch.id(), 0, rowId, row);
        String prefix = "row.result.receipt.";

        assertEquals(snapshot, BatchStateCodec.decodeSnapshot(properties));
        assertEquals(row, BatchStateCodec.decodeRow(overlay, batch.id(), 0, rowId));
        assertEquals("1", overlay.getProperty(prefix + "version"));
        assertEquals("full-file-vmaf-chroma-v1", overlay.getProperty(prefix + "policy"));

        overlay.setProperty(prefix + "version", "2");
        var unknown = BatchStateCodec.decodeRow(overlay, batch.id(), 0, rowId);
        assertEquals(row.outputSha256(), unknown.outputSha256());
        assertTrue(unknown.result().orElseThrow().publicationReceipt().isEmpty());
        overlay.keySet().removeIf(key -> key.toString().startsWith(prefix));
        assertEquals(unknown, BatchStateCodec.decodeRow(overlay, batch.id(), 0, rowId));
        assertEquals(result.chroma(), unknown.result().orElseThrow().chroma());
        assertEquals(result.vmafScore(), unknown.result().orElseThrow().vmafScore());
    }

    @ParameterizedTest
    @ValueSource(strings = {"measuredFrames", "media.TRACKS", "policy", "encoderRecipe"})
    void refusesToReadAnInconsistentKnownPublicationReceipt(String field) throws IOException {
        var batch = batch();
        var previous = verifiedRow(batch, Phase.PUBLISHED);
        var prior = previous.result().orElseThrow();
        var published = new Av1ConversionResult(prior.destination(), prior.targetVmaf(), prior.crf(), prior.vmafScore(),
                prior.sourceBytes(), prior.candidateBytes(), prior.rejectionCode(), false, Optional.empty(), Optional.empty(),
                List.of(), Optional.of(new ChromaReport(80, BigDecimal.valueOf(33), BigDecimal.valueOf(37), BigDecimal.valueOf(20))),
                Optional.of(receipt()));
        var row = new StoredRow(Phase.PUBLISHED, Optional.of(published), previous.sourceSha256(), previous.outputSha256(),
                Optional.empty());
        var rowId = batch.rowIds().getFirst();
        var overlay = BatchStateCodec.encodeRow(batch.id(), 0, rowId, row);
        overlay.setProperty("row.result.receipt." + field, switch (field) {
            case "measuredFrames" -> "79";
            case "media.TRACKS" -> "NOT_VERIFIED";
            case "policy" -> "unrecognized-policy";
            default -> "my-private-video";
        });
        assertThrows(IOException.class, () -> BatchStateCodec.decodeRow(overlay, batch.id(), 0, rowId));
    }

    private static PublicationReceipt receipt() {
        return receipt("svt-av1-420-lp4-v1", 8);
    }

    private static PublicationReceipt receipt(String recipeId, int preset) {
        return new PublicationReceipt("vmaf", "vmaf_v0.6.1", Coverage.FULL_FILE, 80, 80,
                Map.of(MediaCheck.READABILITY, CheckResult.PASSED, MediaCheck.DIMENSIONS, CheckResult.PASSED,
                        MediaCheck.TIMELINE, CheckResult.PASSED, MediaCheck.COLOR, CheckResult.PASSED,
                        MediaCheck.TRACKS, CheckResult.PASSED),
                new PublicationReceipt.Recipe(AudioMode.COPY, false, Optional.of(recipeId), OptionalInt.of(preset)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNSUPPORTED_SOURCE_MP4_DISPLAY_PROFILE", "UNSUPPORTED_SOURCE_MP4_DISPLAY_MATRIX",
            "UNSUPPORTED_SOURCE_UNSUPPORTED_VIDEO_FRAME_METADATA", "UNSUPPORTED_SOURCE_MP4_COLOR_DECLARATION",
            "UNSUPPORTED_SOURCE_METT_SAMPLE_TIMELINE"})
    void persistsSpecificVideoMetadataRefusalsWithTheLegacyFallback(String issue) throws IOException {
        String legacyIssue = "UNSUPPORTED_SOURCE_UNSUPPORTED_VIDEO_METADATA";
        var previous = batch();
        var rejected = new StoredRow(Phase.REJECTED, Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(issue));
        var batch = new StoredBatch(previous.id(), previous.targetVmaf(), previous.plan(),
                List.of(rejected, emptyRow(Phase.BLOCKED)));
        var snapshot = new BatchStateCodec.Snapshot(UUID.randomUUID(), batch);
        var data = BatchStateCodec.encodeSnapshot(snapshot);
        var rowId = batch.rowIds().getFirst();
        var overlay = BatchStateCodec.encodeRow(batch.id(), 0, rowId, rejected);

        assertEquals(legacyIssue, data.getProperty("0.row.issue"));
        assertEquals(legacyIssue, overlay.getProperty("row.issue"));
        assertEquals(snapshot, BatchStateCodec.decodeSnapshot(data));
        assertEquals(rejected, BatchStateCodec.decodeRow(overlay, batch.id(), 0, rowId));

        data.remove("0.row.issue.videoMetadataReason");
        overlay.remove("row.issue.videoMetadataReason");
        var legacy = BatchStateCodec.decodeSnapshot(data).batch().rows().getFirst();
        assertEquals(Optional.of(legacyIssue), legacy.issue());
        assertEquals(legacy, BatchStateCodec.decodeRow(overlay, batch.id(), 0, rowId));

        overlay.setProperty("row.issue.videoMetadataReason", "UNSUPPORTED_SOURCE_TIMECODE_TRACK");
        assertThrows(IOException.class, () -> BatchStateCodec.decodeRow(overlay, batch.id(), 0, rowId));
        overlay.setProperty("row.issue.videoMetadataReason", issue);
        overlay.setProperty("row.issue", "UNSUPPORTED_SOURCE_TIMECODE_TRACK");
        assertThrows(IOException.class, () -> BatchStateCodec.decodeRow(overlay, batch.id(), 0, rowId));
    }

    @Test
    void persistsTransferConflictWithThePreviousMp4ColorRefusalAsFallback() {
        String key = "row.issue";
        String detailed = "UNSUPPORTED_SOURCE_MP4_TRANSFER_CONFLICT";
        String fallback = "UNSUPPORTED_SOURCE_MP4_COLOR_DECLARATION";
        var data = new Properties();

        BatchSourceDiagnostics.writeIssue(data, key, Optional.of(detailed));

        assertEquals(Optional.of(detailed), BatchSourceDiagnostics.readIssue(data, key));
        assertEquals("UNSUPPORTED_SOURCE_UNSUPPORTED_VIDEO_METADATA", data.getProperty(key));
        assertEquals(fallback, data.getProperty(key + ".videoMetadataReason"));
        data.remove(key + ".mp4TransferConflict");
        assertEquals(Optional.of(fallback), BatchSourceDiagnostics.readIssue(data, key));

        data.setProperty(key + ".mp4TransferConflict", "true");
        data.remove(key + ".videoMetadataReason");
        assertThrows(IllegalArgumentException.class, () -> BatchSourceDiagnostics.readIssue(data, key));
    }

    @Test
    void savesAConfiguredOrderWithoutReassigningTheRecipeOrAnExistingResult() throws IOException {
        var old = batch();
        var store = new LocalBatchStore(state());
        try (var locked = store.open()) {
            locked.replace(old);
        }
        assertEquals("4", readProperties(state().resolve("batch.properties")).getProperty("schema"));
        try (var locked = store.open()) {
            var inherited = locked.load().orElseThrow();
            assertEquals(List.of(0), inherited.executionOrder());
            assertEquals(inherited.defaultRecipe(), inherited.recipeFor(0));
        }

        var first = old.plan().entries().getFirst();
        var lut = new VideoTreatment.Lut(directory.resolve("S-Log3 vers Rec.709.cube"), "a".repeat(64));
        var recipe = new BatchRecipe(99, AudioMode.FLAC, new VideoTreatment(Optional.of(lut)));
        Path sourcePath = directory.resolve("portrait.mov");
        var source = new FileIdentity(sourcePath, Optional.of("device/portrait"), 5000,
                RECORDED_AT, RECORDED_AT.minus(Duration.ofHours(1)));
        var second = new Entry(sourcePath, Optional.of(source), first.outputRoot(),
                first.outputRoot().map(path -> path.resolve("portrait-av1.mkv")), Optional.empty(), Optional.of(recipe));
        var plan = new BatchPlan(List.of(first, old.plan().entries().getLast(), second));
        var next = new StoredBatch(UUID.randomUUID(), 97, plan,
                List.of(emptyRow(Phase.PENDING), emptyRow(Phase.BLOCKED), emptyRow(Phase.PENDING)));
        var verified = verifiedRow(next, Phase.PUBLISHED);
        try (var locked = store.open()) {
            locked.replace(next);
            locked.saveRow(next.id(), 0, verified);
            var generation = activeGeneration();
            locked.saveExecutionOrder(next.id(), List.of(2, 0));
            assertEquals(generation, activeGeneration());
        }
        assertEquals("5", readProperties(state().resolve("batch.properties")).getProperty("schema"));
        try (var locked = new LocalBatchStore(state()).open()) {
            var reopened = locked.load().orElseThrow();
            assertEquals(plan, reopened.plan());
            assertEquals(next.rowIds(), reopened.rowIds());
            assertEquals(next.defaultRecipe(), reopened.recipeFor(0));
            assertEquals(recipe, reopened.recipeFor(2));
            assertEquals(verified, reopened.rows().getFirst());
            assertEquals(List.of(2, 0), reopened.executionOrder());
            locked.archiveActive(next.id(), RECORDED_AT);
            assertEquals(reopened, locked.loadArchived(next.id()).orElseThrow());
        }
    }

    @Test
    void persistsAnExplicitVerifiedOutputExclusionWithSchemaSix() throws IOException {
        var store = new LocalBatchStore(state());
        var selected = batchWithVerifiedOutputExcluded();
        try (var locked = store.open()) {
            locked.replace(selected);
        }

        var data = readProperties(state().resolve("batch.properties"));
        assertEquals("6", data.getProperty("schema"));
        assertEquals("VERIFIED_OUTPUT_EXCLUDED", data.getProperty("1.entry.problem"));
        assertEquals("BLOCKED", data.getProperty("1.row.phase"));
        try (var locked = new LocalBatchStore(state()).open()) {
            var restored = locked.load().orElseThrow();
            assertEquals(selected, restored);
            assertEquals(List.of(0), restored.executionOrder());
            locked.archiveActive(restored.id(), RECORDED_AT);
            assertEquals(selected, locked.loadArchived(restored.id()).orElseThrow());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"4", "5"})
    void rejectsAVerifiedOutputExclusionInAnOlderSchema(String schema) throws IOException {
        var store = new LocalBatchStore(state());
        var selected = batchWithVerifiedOutputExcluded();
        try (var locked = store.open()) {
            locked.replace(selected);
        }
        Path snapshot = state().resolve("batch.properties");
        var data = readProperties(snapshot);
        data.setProperty("schema", schema);
        writeProperties(snapshot, data);

        try (var locked = new LocalBatchStore(state()).open()) {
            assertEquals(Reason.CORRUPT, assertThrows(BatchStoreException.class, locked::load).reason());
        }
        assertEquals(data, readProperties(snapshot));
    }

    @Test
    void loadsAnApprovedMixedBatchWrittenByThePreviousVersion() throws IOException {
        // Written by LocalBatchStore at e89bab9. Only the root path varies by test environment.
        Files.createDirectory(state());
        Files.writeString(state().resolve("batch.properties"), """
                0.entry.destination=/fixture/exports-A/A-selection.mkv
                0.entry.id=13000001-0000-4000-8000-000000000001
                0.entry.identity.bytes=32768
                0.entry.identity.created=2026-07-14T10\\:24\\:37.418Z
                0.entry.identity.modified=2026-07-14T11\\:24\\:37.418Z
                0.entry.identity.path=/fixture/A.mov
                0.entry.outputRoot=/fixture/exports-A
                0.entry.recipe.audio=FLAC
                0.entry.recipe.lut.path=/fixture/camera.cube
                0.entry.recipe.lut.sha256=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
                0.entry.recipe.target=99
                0.entry.source=/fixture/A.mov
                0.row.phase=PENDING
                1.entry.destination=/fixture/exports-B/B-selection.mkv
                1.entry.id=13000001-0000-4000-8000-000000000002
                1.entry.identity.bytes=32768
                1.entry.identity.created=2026-07-14T10\\:24\\:37.418Z
                1.entry.identity.modified=2026-07-14T11\\:24\\:37.418Z
                1.entry.identity.path=/fixture/B.mov
                1.entry.outputRoot=/fixture/exports-B
                1.entry.source=/fixture/B.mov
                1.row.phase=PENDING
                batch.applyLut=false
                batch.audio=PCM
                batch.executionOrder=1,0
                batch.generation=8617aa32-943d-4551-9568-76ccec8d7739
                batch.id=13000000-0000-4000-8000-000000000001
                batch.rows=2
                batch.target=95
                schema=5
                """.replace("/fixture", directory.toString().replace('\\', '/')));

        try (var locked = new LocalBatchStore(state()).open()) {
            var restored = locked.load().orElseThrow();
            var lut = new VideoTreatment.Lut(directory.resolve("camera.cube"), "a".repeat(64));
            assertEquals(new BatchRecipe(99, AudioMode.FLAC, new VideoTreatment(Optional.of(lut))), restored.recipeFor(0));
            assertEquals(new BatchRecipe(95, AudioMode.PCM, VideoTreatment.PRESERVE), restored.recipeFor(1));
            assertEquals(List.of(directory.resolve("exports-A/A-selection.mkv"), directory.resolve("exports-B/B-selection.mkv")),
                    restored.plan().entries().stream().map(entry -> entry.destination().orElseThrow()).toList());
            assertEquals(List.of(UUID.fromString("13000001-0000-4000-8000-000000000001"),
                    UUID.fromString("13000001-0000-4000-8000-000000000002")), restored.rowIds());
            assertEquals(List.of(1, 0), restored.executionOrder());
            assertTrue(restored.resumable());
        }
    }

    @Test
    void restoresTheAudioPolicyAndWeakWindowAndAcceptsAnOlderSnapshot() throws IOException {
        var old = batch();
        var batch = new StoredBatch(old.id(), old.targetVmaf(), old.plan(), old.rows(), AudioMode.FLAC);
        var codec = new LocalBatchStore(state());
        var basic = verifiedRow(batch, Phase.PUBLISHED);
        var published = basic.result().orElseThrow();
        var evidence = new PassageReport(new BigDecimal("95.43"), new BigDecimal("96.092"),
                Duration.ofMillis(120), Duration.ofSeconds(1), 3, 25);
        var chroma = new ChromaReport(80, new BigDecimal("43.37"), new BigDecimal("39.08"), new BigDecimal("20"));
        var reported = new Av1ConversionResult(published.destination(), 97, 38, published.vmafScore(), 5000, 3400,
                Optional.empty(), false, Optional.of(evidence), Optional.of("flac"), List.of(), Optional.of(chroma));
        try (var locked = codec.open()) {
            locked.replace(batch);
            locked.saveRow(batch.id(), 0, new StoredRow(Phase.PUBLISHED, Optional.of(reported), basic.sourceSha256(),
                    basic.outputSha256(), Optional.empty()));
            assertEquals(AudioMode.FLAC, locked.load().orElseThrow().audioMode());
            assertEquals(reported, locked.load().orElseThrow().rows().getFirst().result().orElseThrow());
        }

        var legacy = new Properties();
        Path legacySnapshot = state().resolve("batch.properties");
        try (var reader = Files.newBufferedReader(legacySnapshot)) {
            legacy.load(reader);
        }
        legacy.setProperty("schema", "1");
        legacy.remove("batch.audio");
        try (var writer = Files.newBufferedWriter(legacySnapshot)) {
            legacy.store(writer, null);
        }
        try (var locked = codec.open()) {
            assertEquals(AudioMode.COPY, locked.load().orElseThrow().audioMode());
            assertEquals(VideoTreatment.PRESERVE, locked.load().orElseThrow().videoTreatment());
        }
    }

    @Test
    void persistsTheLutAcrossRestartAndRowUpdates() throws IOException {
        var old = batch();
        var lut = new VideoTreatment.Lut(directory.resolve("S-Log3 vers Rec.709.cube"), "a".repeat(64));
        var treatment = new VideoTreatment(Optional.of(lut));
        var approved = new StoredBatch(old.id(), old.targetVmaf(), old.plan(), old.rows(), AudioMode.FLAC, treatment);
        var store = new LocalBatchStore(state());
        var prepared = verifiedRow(approved, Phase.PREPARED);

        try (var locked = store.open()) {
            locked.replace(approved);
            locked.saveRow(approved.id(), 0, prepared);
        }

        try (var locked = new LocalBatchStore(state()).open()) {
            var restored = locked.load().orElseThrow();
            assertEquals(treatment, restored.videoTreatment());
            assertEquals(AudioMode.FLAC, restored.audioMode());
            assertEquals(prepared, restored.rows().getFirst());
        }

        Path snapshot = state().resolve("batch.properties");
        var data = new Properties();
        try (var reader = Files.newBufferedReader(snapshot)) {
            data.load(reader);
        }
        assertEquals("4", data.getProperty("schema"));
        data.remove("batch.lut.sha256");
        try (var writer = Files.newBufferedWriter(snapshot)) {
            data.store(writer, null);
        }
        try (var locked = store.open()) {
            assertEquals(Reason.CORRUPT, assertThrows(BatchStoreException.class, locked::load).reason());
        }
    }

    @Test
    void migratesLegacyLutSnapshotsAndRowOverlaysWithStableIds() throws IOException {
        var old = batch();
        var lut = new VideoTreatment.Lut(directory.resolve("S-Log3 vers Rec.709.cube"), "a".repeat(64));
        var treatment = new VideoTreatment(Optional.of(lut));
        var approved = new StoredBatch(old.id(), old.targetVmaf(), old.plan(), old.rows(), AudioMode.FLAC, treatment);
        var savedRow = verifiedRow(approved, Phase.PUBLISHED);
        var store = new LocalBatchStore(state());
        try (var locked = store.open()) {
            locked.replace(approved);
            locked.saveRow(approved.id(), 0, savedRow);
        }

        var snapshot = state().resolve("batch.properties");
        var legacy = readProperties(snapshot);
        legacy.setProperty("schema", "3");
        legacy.remove("batch.applyLut");
        for (int index = 0; index < approved.rows().size(); index++) {
            legacy.remove(index + ".entry.id");
        }
        writeProperties(snapshot, legacy);
        var overlay = rowFile(legacy.getProperty("batch.generation"));
        var row = readProperties(overlay);
        row.setProperty("schema", "2");
        row.remove("row.id");
        writeProperties(overlay, row);

        List<UUID> identities;
        try (var locked = store.open()) {
            var migrated = locked.load().orElseThrow();
            identities = migrated.rowIds();
            assertEquals(StoredBatch.legacyRowIds(approved.id(), 2), identities);
            assertEquals(treatment, migrated.videoTreatment());
            assertEquals(AudioMode.FLAC, migrated.audioMode());
            assertEquals(savedRow, migrated.rows().getFirst());
        }
        try (var locked = new LocalBatchStore(state()).open()) {
            assertEquals(identities, locked.load().orElseThrow().rowIds());
            locked.archiveActive(approved.id(), RECORDED_AT);
        }
        try (var locked = store.open()) {
            var archived = locked.loadArchived(approved.id()).orElseThrow();
            assertEquals(identities, archived.rowIds());
            assertEquals(savedRow, archived.rows().getFirst());
            assertEquals(treatment, archived.videoTreatment());
        }
    }

    @Test
    void rejectsAnOverlayThatNoLongerMatchesTheStoredRowIdentity() throws IOException {
        var batch = batch();
        var store = new LocalBatchStore(state());
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.saveRow(batch.id(), 0, verifiedRow(batch, Phase.PUBLISHED));
        }
        var overlay = rowFile(activeGeneration());
        var data = readProperties(overlay);
        data.setProperty("row.id", batch.rowIds().get(1).toString());
        writeProperties(overlay, data);
        try (var locked = store.open()) {
            assertEquals(Reason.CORRUPT, assertThrows(BatchStoreException.class, locked::load).reason());
        }
    }

    @Test
    void retainsMultipleLotsAndTheirLineageBehindTheNewActiveLot() throws IOException {
        var store = new LocalBatchStore(state());
        var first = batch();
        var second = batch();
        second = new StoredBatch(second.id(), second.targetVmaf(), second.plan(), second.rows(), second.audioMode(),
                second.videoTreatment(), List.of(UUID.randomUUID(), UUID.randomUUID()), Optional.of(first.id()));
        var active = batch();
        var published = verifiedRow(first, Phase.PUBLISHED);
        try (var locked = store.open()) {
            locked.replace(first);
            locked.saveRow(first.id(), 0, published);
            locked.archiveActive(first.id(), RECORDED_AT);
            locked.replace(second);
            locked.archiveActive(second.id(), RECORDED_AT.plusSeconds(5));
            locked.replace(active);
        }
        try (var locked = new LocalBatchStore(state()).open()) {
            var history = locked.history();
            assertEquals(List.of(second.id(), first.id()), history.stream().map(entry -> entry.id()).toList());
            var recorded = history.getLast();
            assertEquals(RECORDED_AT, recorded.archivedAt());
            assertEquals(2, recorded.rowCount());
            assertEquals(1, recorded.count(Phase.PUBLISHED));
            assertEquals(1, recorded.count(Phase.BLOCKED));
            assertEquals(List.of("forme secrète.mov", "indisponible.mkv"), recorded.sourceNames());
            assertEquals(published, locked.loadArchived(first.id()).orElseThrow().rows().getFirst());
            assertEquals(Optional.of(first.id()), locked.loadArchived(second.id()).orElseThrow().retryOf());
            assertEquals(second.rowIds(), locked.loadArchived(second.id()).orElseThrow().rowIds());
            assertEquals(active, locked.load().orElseThrow());
        }
    }

    @Test
    void resumesArchivingIfTheActiveReferenceSurvivesItsSavedIndex() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        byte[] activeBefore;
        var activePath = state().resolve("batch.properties");
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.saveRow(batch.id(), 0, verifiedRow(batch, Phase.PREPARED));
            activeBefore = Files.readAllBytes(activePath);
            locked.archiveActive(batch.id(), RECORDED_AT);
        }
        // Simulate process termination after the archive commit, before the active reference was detached.
        Files.write(activePath, activeBefore);
        var published = verifiedRow(batch, Phase.PUBLISHED);
        try (var locked = new LocalBatchStore(state()).open()) {
            assertTrue(locked.history().isEmpty());
            assertTrue(locked.loadArchived(batch.id()).isEmpty());
            assertEquals(Reason.CHANGED, assertThrows(BatchStoreException.class,
                    () -> locked.deleteArchived(batch.id())).reason());
            locked.saveRow(batch.id(), 0, published);
            locked.archiveActive(batch.id(), RECORDED_AT.plusSeconds(1));
            assertEquals(1, locked.history().size());
            assertEquals(published, locked.loadArchived(batch.id()).orElseThrow().rows().getFirst());
            assertTrue(locked.load().isEmpty());
        }
    }

    @Test
    void keepsCurrentMediaAndJournalWhenRemovingOnlyOneReport() throws IOException {
        var store = new LocalBatchStore(state());
        var kept = batch();
        var removed = batch();
        var active = batch();
        var source = active.plan().entries().getFirst().source();
        var output = active.plan().entries().getFirst().destination().orElseThrow();
        Files.createDirectories(source.getParent());
        Files.createDirectories(output.getParent());
        Files.writeString(source, "original");
        Files.writeString(output, "published");
        var export = directory.resolve("journal.csv");
        try (var locked = store.open()) {
            locked.replace(kept);
            locked.saveRow(kept.id(), 0, verifiedRow(kept, Phase.PUBLISHED));
            var keptOverlay = rowFile(activeGeneration());
            locked.archiveActive(kept.id(), RECORDED_AT);
            locked.replace(removed);
            locked.saveRow(removed.id(), 0, verifiedRow(removed, Phase.PUBLISHED));
            var removedOverlay = rowFile(activeGeneration());
            locked.archiveActive(removed.id(), RECORDED_AT.plusSeconds(1));
            locked.replace(active);
            locked.record(attempt(active));
            locked.export(export);
            String exported = Files.readString(export);

            locked.deleteArchived(removed.id());
            locked.deleteArchived(removed.id());
            assertFalse(Files.exists(removedOverlay));
            assertTrue(Files.exists(keptOverlay));
            assertEquals(List.of(kept.id()), locked.history().stream().map(entry -> entry.id()).toList());
            assertEquals(active, locked.load().orElseThrow());
            assertTrue(locked.loadArchived(removed.id()).isEmpty());
            var secondExport = directory.resolve("journal-après-suppression.csv");
            locked.export(secondExport);
            assertEquals(exported, Files.readString(secondExport));

            locked.purgeAttempts();
            assertEquals(Reason.NO_ATTEMPTS, assertThrows(BatchStoreException.class,
                    () -> locked.export(directory.resolve("journal-vide.csv"))).reason());
            assertEquals(active, locked.load().orElseThrow());
            assertTrue(locked.loadArchived(kept.id()).isPresent());
            assertEquals("original", Files.readString(source));
            assertEquals("published", Files.readString(output));
            assertEquals(exported, Files.readString(export));

            locked.purge();
            assertTrue(locked.history().isEmpty());
            assertTrue(locked.load().isEmpty());
            assertFalse(Files.exists(keptOverlay));
            assertEquals("original", Files.readString(source));
            assertEquals("published", Files.readString(output));
            assertEquals(exported, Files.readString(export));
        }
    }

    @Test
    void finishesThePreviouslyRequestedDeletionAfterReopening() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        Path overlay;
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.saveRow(batch.id(), 0, verifiedRow(batch, Phase.PUBLISHED));
            overlay = rowFile(activeGeneration());
            locked.archiveActive(batch.id(), RECORDED_AT);
        }
        var index = state().resolve("archive-" + batch.id() + ".properties");
        var details = state().resolve("report-" + batch.id() + ".properties");
        var data = readProperties(index);
        data.setProperty("deleting", "true");
        writeProperties(index, data);
        try (var locked = store.open()) {
            assertTrue(locked.loadArchived(batch.id()).isEmpty());
            assertTrue(locked.history().isEmpty());
            assertFalse(Files.exists(index));
            assertFalse(Files.exists(details));
            assertFalse(Files.exists(overlay));
        }
    }

    @Test
    void refusesToEraseAnotherReportsRowsAfterACorruptedDeletionMarker() throws IOException {
        var store = new LocalBatchStore(state());
        var kept = batch();
        var removed = batch();
        var finished = verifiedRow(kept, Phase.PUBLISHED);
        String generation;
        try (var locked = store.open()) {
            locked.replace(kept);
            locked.saveRow(kept.id(), 0, finished);
            generation = activeGeneration();
            locked.archiveActive(kept.id(), RECORDED_AT);
            locked.replace(removed);
            locked.archiveActive(removed.id(), RECORDED_AT.plusSeconds(1));
        }
        var index = state().resolve("archive-" + removed.id() + ".properties");
        var data = readProperties(index);
        data.setProperty("deleting", "true");
        data.setProperty("generation", generation);
        writeProperties(index, data);
        try (var locked = store.open()) {
            assertEquals(Reason.CORRUPT, assertThrows(BatchStoreException.class,
                    () -> locked.deleteArchived(removed.id())).reason());
            assertEquals(List.of(kept.id()), locked.history().stream().map(entry -> entry.id()).toList());
            assertEquals(finished, locked.loadArchived(kept.id()).orElseThrow().rows().getFirst());
            assertTrue(Files.exists(rowFile(generation)));
        }
    }

    @Test
    void canReadSavedReportsWhileTheCurrentLotIsUnreadable() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        var active = batch();
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.archiveActive(batch.id(), RECORDED_AT);
            locked.replace(active);
        }
        Files.writeString(state().resolve("batch.properties"), "schema=unknown\n");
        try (var locked = store.open()) {
            assertEquals(Reason.CORRUPT, assertThrows(BatchStoreException.class, locked::load).reason());
            assertEquals(batch.id(), locked.history().getFirst().id());
            assertEquals(batch, locked.loadArchived(batch.id()).orElseThrow());
            assertEquals(Reason.CORRUPT, assertThrows(BatchStoreException.class,
                    () -> locked.deleteArchived(batch.id())).reason());
        }
    }

    @Test
    void readsOnlyPublishedProofsForMatchingPathsAndKeepsMultipleGenerations() throws Exception {
        var store = new LocalBatchStore(state());
        var archived = batch();
        var prepared = batch();
        var active = batch();
        var output = active.plan().entries().getFirst().destination().orElseThrow();
        String currentHash = "e".repeat(64);
        try (var locked = store.open()) {
            locked.replace(archived);
            locked.saveRow(archived.id(), 0, verifiedRow(archived, Phase.PUBLISHED));
            locked.archiveActive(archived.id(), RECORDED_AT);
            locked.replace(prepared);
            locked.saveRow(prepared.id(), 0, verifiedRow(prepared, Phase.PREPARED));
            locked.archiveActive(prepared.id(), RECORDED_AT.plusSeconds(1));
            locked.replace(active);
            var finished = verifiedRow(active, Phase.PUBLISHED);
            locked.saveRow(active.id(), 0, new StoredRow(Phase.PUBLISHED, finished.result(), finished.sourceSha256(),
                    Optional.of(currentHash), Optional.empty()));
        }

        var snapshot = store.proofs(Set.of(output, output.resolveSibling("copie.mkv")));

        assertEquals(List.of(new Proof(output, 3400, currentHash), new Proof(output, 3400, OUTPUT_HASH)),
                snapshot.proofs());
        assertFalse(snapshot.partial());
        // Reading the durable proof does not depend on either media path being accessible.
        assertFalse(Files.exists(output.getParent()));
        assertFalse(Files.exists(active.plan().entries().getFirst().source().getParent()));
    }

    @Test
    void omitsDeletedAndDeletingReportsWithoutChangingStateOrMedia() throws Exception {
        var store = new LocalBatchStore(state());
        var deleted = batch();
        var deleting = batch();
        var output = deleted.plan().entries().getFirst().destination().orElseThrow();
        Files.createDirectory(output.getParent());
        Files.writeString(output, "La sortie reste où elle est");
        try (var locked = store.open()) {
            locked.replace(deleted);
            locked.saveRow(deleted.id(), 0, verifiedRow(deleted, Phase.PUBLISHED));
            locked.archiveActive(deleted.id(), RECORDED_AT);
            locked.replace(deleting);
            locked.saveRow(deleting.id(), 0, verifiedRow(deleting, Phase.PUBLISHED));
            locked.archiveActive(deleting.id(), RECORDED_AT.plusSeconds(1));
            locked.deleteArchived(deleted.id());
        }
        Path index = state().resolve("archive-" + deleting.id() + ".properties");
        Path details = state().resolve("report-" + deleting.id() + ".properties");
        var deletion = readProperties(index);
        deletion.setProperty("deleting", "true");
        writeProperties(index, deletion);

        var snapshot = store.proofs(Set.of(output));

        assertTrue(snapshot.proofs().isEmpty());
        assertFalse(snapshot.partial());
        assertEquals(deletion, readProperties(index));
        assertTrue(Files.exists(details));
        assertEquals("La sortie reste où elle est", Files.readString(output));
    }

    @Test
    void keepsIndependentProofsWhenAnOlderMatchingRowHasIncompleteEvidence() throws Exception {
        var store = new LocalBatchStore(state());
        var archived = batch();
        var active = batch();
        var output = archived.plan().entries().getFirst().destination().orElseThrow();
        Path archivedRow;
        Path activeRow;
        try (var locked = store.open()) {
            locked.replace(archived);
            locked.saveRow(archived.id(), 0, verifiedRow(archived, Phase.PUBLISHED));
            archivedRow = rowFile(activeGeneration());
            locked.archiveActive(archived.id(), RECORDED_AT);
            locked.replace(active);
            locked.saveRow(active.id(), 0, verifiedRow(active, Phase.PUBLISHED));
            activeRow = rowFile(activeGeneration());
        }
        var older = readProperties(archivedRow);
        older.setProperty("schema", "2");
        older.remove("row.id");
        older.remove("row.sourceSha256");
        writeProperties(archivedRow, older);
        assertEquals(2, store.proofs(Set.of(output)).proofs().size());

        var incomplete = readProperties(activeRow);
        incomplete.remove("row.outputSha256");
        writeProperties(activeRow, incomplete);

        var snapshot = store.proofs(Set.of(output));

        assertEquals(List.of(new Proof(output, 3400, OUTPUT_HASH)), snapshot.proofs());
        assertTrue(snapshot.partial());
        assertEquals(incomplete, readProperties(activeRow));
        assertFalse(store.proofs(Set.of(output.resolveSibling("introuvable.mkv"))).partial());
    }

    @Test
    void keepsArchivedProofsWhenOtherHistoryRecordsCannotBeRead() throws Exception {
        var store = new LocalBatchStore(state());
        var archived = batch();
        var corrupt = batch();
        var output = archived.plan().entries().getFirst().destination().orElseThrow();
        try (var locked = store.open()) {
            locked.replace(archived);
            locked.saveRow(archived.id(), 0, verifiedRow(archived, Phase.PUBLISHED));
            locked.archiveActive(archived.id(), RECORDED_AT);
            locked.replace(corrupt);
            locked.saveRow(corrupt.id(), 0, verifiedRow(corrupt, Phase.PUBLISHED));
            locked.archiveActive(corrupt.id(), RECORDED_AT.plusSeconds(1));
            locked.replace(batch());
        }
        Files.writeString(state().resolve("batch.properties"), "schema=unknown\n");
        Files.writeString(state().resolve("report-" + corrupt.id() + ".properties"), "schema=unknown\n");
        Files.writeString(state().resolve("archive-" + UUID.randomUUID() + ".properties"), "schema=unknown\n");

        var snapshot = store.proofs(Set.of(output));

        assertTrue(snapshot.partial());
        assertEquals(List.of(new Proof(output, 3400, OUTPUT_HASH)), snapshot.proofs());
    }

    @Test
    void skipsTheArchiveReferenceIfItsActiveGenerationSurvivesArchiving() throws Exception {
        var store = new LocalBatchStore(state());
        var batch = batch();
        var output = batch.plan().entries().getFirst().destination().orElseThrow();
        Path activePath = state().resolve("batch.properties");
        byte[] active;
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.saveRow(batch.id(), 0, verifiedRow(batch, Phase.PUBLISHED));
            active = Files.readAllBytes(activePath);
            locked.archiveActive(batch.id(), RECORDED_AT);
        }
        Files.write(activePath, active);

        var snapshot = store.proofs(Set.of(output));

        assertEquals(List.of(new Proof(output, 3400, OUTPUT_HASH)), snapshot.proofs());
        assertFalse(snapshot.partial());
    }

    @Test
    void requiresTheStateLockOnlyForNonemptyUninterruptedProofRequests() throws Exception {
        var store = new LocalBatchStore(state());
        assertTrue(store.proofs(Set.of()).proofs().isEmpty());
        var candidates = Set.of(directory.resolve("sortie.mkv"));
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> store.proofs(candidates));
        } finally {
            Thread.interrupted();
        }
        assertFalse(Files.exists(state()));
        try (var ignored = store.open()) {
            assertEquals(Reason.IN_USE, assertThrows(BatchStoreException.class, () -> store.proofs(candidates)).reason());
        }
    }

    @Test
    void exportsTheCopyPolicyForAnAttemptSavedBeforeTheSelectorExisted() throws IOException {
        var codec = new LocalBatchStore(state());
        var approved = batch();
        try (var locked = codec.open()) {
            locked.replace(approved);
            locked.record(attempt(approved));
        }
        Path legacyAttempt;
        try (var entries = Files.list(state())) {
            legacyAttempt = entries.filter(path -> path.getFileName().toString().startsWith("attempt-"))
                    .findFirst().orElseThrow();
        }
        var data = new Properties();
        try (var reader = Files.newBufferedReader(legacyAttempt)) {
            data.load(reader);
        }
        data.setProperty("schema", "1");
        data.remove("audio_mode");
        try (var writer = Files.newBufferedWriter(legacyAttempt)) {
            data.store(writer, null);
        }
        Path export = directory.resolve("legacy-attempts.csv");
        try (var locked = codec.open()) {
            locked.export(export);
        }

        String csv = Files.readString(export);
        assertTrue(csv.contains("\"audio_mode\""));
        assertTrue(csv.contains("\"COPY\""));
    }

    @Test
    void replacementRemovesOldRowOverlaysEvenWhenTheBatchIdStaysTheSame() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.saveRow(batch.id(), 0, verifiedRow(batch, Phase.PUBLISHED));
            locked.replace(batch);
        }
        try (var locked = store.open()) {
            assertEquals(batch, locked.load().orElseThrow());
            var failure = assertThrows(BatchStoreException.class,
                    () -> locked.saveRow(UUID.randomUUID(), 0, emptyRow(Phase.FAILED)));
            assertEquals(Reason.CHANGED, failure.reason());
        }
    }

    @Test
    void acquiresAnExclusiveLeaseAndReleasesItOnClose() throws Exception {
        var store = new LocalBatchStore(state());
        try (var locked = store.open()) {
            var failure = assertThrows(BatchStoreException.class, () -> new LocalBatchStore(state()).open());
            assertEquals(Reason.IN_USE, failure.reason());
            verifyLockFromAnotherProcess(true);
        }
        try (var locked = store.open()) {
            assertTrue(locked.load().isEmpty());
        }
        verifyLockFromAnotherProcess(false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"broken=1\n", "schema=999\n",
            "schema=1\nbatch.id=062b1694-5813-4f89-9f4d-14e31ca80b35\nbatch.generation=fb89c736-375d-48e8-92d4-06cf33ef3690\n"
                    + "batch.target=97\nbatch.rows=50001\n"})
    void refusesMalformedOrOversizedSchemasWithoutTruncatingTheState(String contents) throws IOException {
        Files.createDirectory(state());
        Path active = Files.writeString(state().resolve("batch.properties"), contents);
        try (var locked = new LocalBatchStore(state()).open()) {
            var failure = assertThrows(BatchStoreException.class, locked::load);
            assertEquals(Reason.CORRUPT, failure.reason());
            assertEquals(contents, Files.readString(active));
        }
    }

    @Test
    void rejectsACorruptedRowThatReferencesADifferentDestination() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.saveRow(batch.id(), 0, verifiedRow(batch, Phase.PUBLISHED));
        }
        Path row;
        try (var paths = Files.list(state())) {
            row = paths.filter(path -> path.getFileName().toString().startsWith("row-")).findFirst().orElseThrow();
        }
        String differentDestination = directory.resolve("autre.mkv").toString().replace("\\", "\\\\");
        Files.writeString(row, Files.readString(row) + "\nrow.result.path=" + differentDestination + "\n");

        try (var locked = store.open()) {
            var failure = assertThrows(BatchStoreException.class, locked::load);
            assertEquals(Reason.CORRUPT, failure.reason());
        }
        assertFalse(Files.exists(directory.resolve("autre.mkv")));
    }

    @Test
    void retainsAttemptEvidenceAfterArchivingAndNeverReplacesACsvExport() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        Path export = directory.resolve("mesures.csv");
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.record(attempt(batch));
            locked.archiveActive(batch.id(), RECORDED_AT);
            assertTrue(locked.load().isEmpty());

            locked.export(export);
            String csv = Files.readString(export);
            assertTrue(csv.contains("\"target_vmaf\""));
            assertTrue(csv.contains("\"frames\""));
            assertTrue(csv.contains("\"FULL_FILE\",\"38\",\"8\",\"1600\",\"PASSED\""));
            assertTrue(csv.contains("\"98.51\",\"vmaf_v0.6.1\",\"3.0.0\",\"FULL_FILE\",\"80\""));
            assertTrue(csv.contains("\"'  =1+1\""));
            assertFalse(csv.contains("source_sha256"));
            assertFalse(csv.contains(SOURCE_HASH));
            assertFalse(csv.contains("forme secrète"));

            assertThrows(FileAlreadyExistsException.class, () -> locked.export(export));
            assertEquals(csv, Files.readString(export));
        }
    }

    @Test
    void purgeLeavesMediaExportsAndUnrelatedFilesUntouched() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        Path source = batch.plan().entries().getFirst().source();
        Path published = batch.plan().entries().getFirst().destination().orElseThrow();
        Files.createDirectories(source.getParent());
        Files.writeString(source, "source");
        Files.createDirectories(published.getParent());
        Files.writeString(published, "video");

        try (var locked = store.open()) {
            locked.replace(batch);
            locked.saveRow(batch.id(), 0, verifiedRow(batch, Phase.PUBLISHED));
            locked.record(attempt(batch));
            Files.writeString(state().resolve("unrelated.properties"), "keep");
            Path registry = Files.createDirectory(state().resolve("workspaces"));
            Path workspaceRecord = Files.writeString(registry.resolve("workspace-" + UUID.randomUUID() + ".properties"),
                    "directory=" + source.toAbsolutePath());
            Path unrelatedWorkspaceRecord = Files.writeString(registry.resolve("unrelated.properties"), "keep");
            Path export = directory.resolve("rapport.csv");
            locked.export(export);

            locked.purge();

            assertTrue(locked.load().isEmpty());
            try (var paths = Files.list(state())) {
                assertEquals(List.of("diagnostic.lock", "state.lock", "unrelated.properties", "workspaces"),
                        paths.map(path -> path.getFileName().toString()).sorted().toList());
            }
            assertFalse(Files.exists(workspaceRecord));
            assertEquals("keep", Files.readString(unrelatedWorkspaceRecord));
            assertEquals("keep", Files.readString(state().resolve("unrelated.properties")));
            assertEquals("source", Files.readString(source));
            assertEquals("video", Files.readString(published));
            assertTrue(Files.size(export) > 0);
        }
    }

    @Test
    void leavesNoFileWhenTheJournalIsEmpty() throws IOException {
        Path export = directory.resolve("rapport.csv");
        try (var locked = new LocalBatchStore(state()).open()) {
            var failure = assertThrows(BatchStoreException.class, () -> locked.export(export));

            assertEquals(Reason.NO_ATTEMPTS, failure.reason());
            try (var entries = Files.list(directory)) {
                assertEquals(List.of(state()), entries.toList());
            }
        }
    }

    @Test
    void refusesToExportIntoTheReservedStateDirectory() throws IOException {
        try (var locked = new LocalBatchStore(state()).open()) {
            Path reserved = state().resolve("batch.properties");

            var failure = assertThrows(BatchStoreException.class, () -> locked.export(reserved));

            assertEquals(Reason.WRITE_FAILED, failure.reason());
            assertFalse(Files.exists(reserved));
            assertTrue(locked.load().isEmpty());
        }
    }

    @Test
    void leavesNoPartialExportWhenAnAttemptCannotBeDecoded() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.record(attempt(batch));
            String corruptFile = "attempt-0000000000000000001-" + UUID.randomUUID() + ".properties";
            Files.writeString(state().resolve(corruptFile), "schema=1\nscope=FULL_FILE\n");
            Path export = directory.resolve("rapport.csv");

            var failure = assertThrows(BatchStoreException.class, () -> locked.export(export));

            assertEquals(Reason.CORRUPT, failure.reason());
            assertFalse(Files.exists(export));
            try (var files = Files.list(directory)) {
                assertEquals(List.of(state()), files.toList());
            }
        }
    }

    @Test
    void restoresComparableEvidenceAfterArchivingAndKeepsTheCsvContract() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        Path export = directory.resolve("essais.csv");
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.record(attempt(batch));
            locked.record(observedAttempt(batch, RECORDED_AT, Coverage.FULL_FILE, Outcome.PASSED, null, "98.51"));
            locked.record(observedAttempt(batch, RECORDED_AT.plusSeconds(5), Coverage.FULL_FILE, Outcome.REJECTED,
                    "BELOW_QUALITY_TARGET", "96.999"));
            locked.archiveActive(batch.id(), RECORDED_AT.plusSeconds(10));
        }

        try (var locked = new LocalBatchStore(state()).open()) {
            var history = locked.readAttemptHistory();
            assertEquals(1, history.ignoredAttempts(), "A legacy attempt is still exported but cannot join a cohort");
            assertEquals(2, history.observations().size());
            var accepted = history.observations().getFirst();
            var rejected = history.observations().getLast();
            assertEquals(SOURCE_HASH, accepted.sourceSha256());
            assertEquals(RECORDED_AT, accepted.recordedAt());
            assertEquals(rejected.group(), accepted.group());
            assertEquals("svt-av1-420-lp4-v1", accepted.group().recipeId());
            assertEquals("8.1.4", accepted.group().ffmpegVersion());
            assertEquals("vmaf_v0.6.1", accepted.group().modelVersion());
            assertEquals(AudioMode.COPY, accepted.group().audioMode());
            assertEquals(ProofPolicy.CHROMA_CHECKED, accepted.group().proofPolicy());
            assertEquals("High", accepted.group().source().profile());
            assertEquals("25", accepted.group().source().frameRate());
            assertEquals("bt709", accepted.group().source().matrix());
            assertEquals(5000, accepted.evidence().sourceBytes());
            assertEquals(3400, accepted.evidence().candidateBytes());
            assertEquals(80, accepted.evidence().measurement().orElseThrow().frameCount().orElseThrow());
            assertEquals(OptionalLong.of(80), accepted.evidence().expectedFrameCount());
            assertEquals(Optional.of(chromaEvidence()), accepted.evidence().chroma());
            assertEquals(new BigDecimal("96.999"), rejected.evidence().measurement().orElseThrow().score());
            assertEquals(history, locked.readAttemptHistory());
            locked.export(export);
            String csv = Files.readString(export);
            assertEquals(4, csv.lines().count(), "The export retains both new attempts and the legacy one");
            assertFalse(csv.contains("recipe_id"));
            assertFalse(csv.contains("expected_frames"));
            assertFalse(csv.contains("chroma_minimum_cb_psnr"));
            assertFalse(csv.contains("svt-av1-420-lp4-v1"));
            assertFalse(csv.contains(SOURCE_HASH));
        }
    }

    @Test
    void recentEncodingObservationsIncludeNewMeasurementsAndSurviveOpeningAnotherBatchLock() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        try (var locked = store.open()) {
            locked.replace(batch);
            assertTrue(locked.recentEncodingObservations().isEmpty());
            locked.record(observedAttempt(batch, RECORDED_AT, Coverage.FULL_FILE, Outcome.PASSED, null, "98.51"));
            locked.record(observedAttempt(batch, RECORDED_AT.plusSeconds(5), Coverage.EXCERPTS, Outcome.PASSED,
                    null, "99"));
            assertEquals(1, locked.recentEncodingObservations().size());
        }
        try (var locked = new LocalBatchStore(state()).open()) {
            assertEquals(locked.readAttemptHistory().observations(), locked.recentEncodingObservations());
            locked.purgeAttempts();
            assertTrue(locked.recentEncodingObservations().isEmpty());
        }
    }

    @Test
    void retainsHistoricalAttemptsAndReadsNewChromaRefusalsUnderTheirOwnPolicy() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        Path export = directory.resolve("quality.csv");
        var lowChroma = new ChromaMeasurement(80, new BigDecimal("19.75"), new BigDecimal("41"));

        try (var locked = store.open()) {
            locked.replace(batch);
            locked.record(observedAttempt(batch, RECORDED_AT, Coverage.FULL_FILE, Outcome.PASSED, null, "98.51"));
            Path historical;
            try (var files = Files.list(state())) {
                historical = files.filter(path -> path.getFileName().toString().startsWith("attempt-"))
                        .findFirst().orElseThrow();
            }
            var old = new Properties();
            try (var reader = Files.newBufferedReader(historical)) {
                old.load(reader);
            }
            old.setProperty("history_version", "1");
            old.remove("expected_frames");
            old.remove("chroma_frames");
            old.remove("chroma_minimum_cb_psnr");
            old.remove("chroma_minimum_cr_psnr");
            try (var writer = Files.newBufferedWriter(historical)) {
                old.store(writer, null);
            }

            locked.record(observedAttempt(batch, RECORDED_AT.plusSeconds(1), Coverage.FULL_FILE,
                    Outcome.REJECTED, "CHROMA_BELOW_THRESHOLD", "98.51", OptionalLong.of(80), Optional.of(lowChroma)));
            locked.record(observedAttempt(batch, RECORDED_AT.plusSeconds(2), Coverage.FULL_FILE,
                    Outcome.REJECTED, "CHROMA_NOT_VERIFIED", "98.51", OptionalLong.of(80), Optional.empty()));
            locked.record(observedAttempt(batch, RECORDED_AT.plusSeconds(3), Coverage.FULL_FILE,
                    Outcome.REJECTED, "PARTIAL_VMAF_MEASUREMENT", "98.51", OptionalLong.of(81),
                    Optional.of(new ChromaMeasurement(81, new BigDecimal("41"), new BigDecimal("39")))));
            locked.record(observedAttempt(batch, RECORDED_AT.plusSeconds(4), Coverage.FULL_FILE,
                    Outcome.REJECTED, "CHROMA_NOT_VERIFIED", "98.51", OptionalLong.of(80),
                    Optional.of(new ChromaMeasurement(79, new BigDecimal("41"), new BigDecimal("39")))));
        }

        try (var locked = store.open()) {
            var history = locked.readAttemptHistory();
            assertEquals(3, history.ignoredAttempts());
            assertEquals(2, history.observations().size());
            var historical = history.observations().getFirst();
            var latest = history.observations().getLast();
            assertEquals(ProofPolicy.HISTORICAL, historical.group().proofPolicy());
            assertTrue(historical.evidence().expectedFrameCount().isEmpty());
            assertTrue(historical.evidence().chroma().isEmpty());
            assertEquals(ProofPolicy.CHROMA_CHECKED, latest.group().proofPolicy());
            assertEquals(OptionalLong.of(80), latest.evidence().expectedFrameCount());
            assertEquals(Optional.of(lowChroma), latest.evidence().chroma());
            locked.export(export);
            String csv = Files.readString(export);
            assertEquals(6, csv.lines().count());
            assertTrue(csv.contains("\"CHROMA_BELOW_THRESHOLD\""));
            assertTrue(csv.contains("\"CHROMA_NOT_VERIFIED\""));
            assertTrue(csv.contains("\"PARTIAL_VMAF_MEASUREMENT\""));
            assertFalse(csv.contains("expected_frames"));
        }
    }

    @Test
    void skipsUnqualifiedAndMalformedRecordsWithoutChangingTheStateFiles() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.record(observedAttempt(batch, RECORDED_AT, Coverage.FULL_FILE, Outcome.PASSED, null, "98.51"));
            locked.record(observedAttempt(batch, RECORDED_AT, Coverage.EXCERPTS, Outcome.PASSED, null, "98.51"));
            locked.record(observedAttempt(batch, RECORDED_AT, Coverage.FULL_FILE, Outcome.FAILED,
                    "ENCODING_ERROR", "98.51"));
            locked.record(observedAttempt(batch, RECORDED_AT, Coverage.FULL_FILE, Outcome.PASSED, null, "96.999"));
            var lut = new VideoTreatment.Lut(directory.resolve("S-Log3 vers Rec.709.cube"), "a".repeat(64));
            var rendered = new StoredBatch(batch.id(), batch.targetVmaf(), batch.plan(), batch.rows(), batch.audioMode(),
                    new VideoTreatment(Optional.of(lut)));
            locked.replace(rendered);
            locked.record(observedAttempt(rendered, RECORDED_AT, Coverage.FULL_FILE, Outcome.PASSED, null, "98.51"));
            Path malformed = state().resolve("attempt-0000000000000000001-" + UUID.randomUUID() + ".properties");
            byte[] unreadable = { (byte) 0xff };
            Files.write(malformed, unreadable);
            Path oversized = state().resolve("attempt-0000000000000000002-" + UUID.randomUUID() + ".properties");
            Files.writeString(oversized, " ".repeat(16 * 1024 + 1));

            var history = locked.readAttemptHistory();
            assertEquals(6, history.ignoredAttempts());
            assertEquals(1, history.observations().size());
            assertEquals((byte) 0xff, Files.readAllBytes(malformed)[0]);
            assertEquals(16 * 1024 + 1, Files.size(oversized));
            assertEquals(rendered, locked.load().orElseThrow());
        }
    }

    @Test
    void historyRequiresAnOpenLock() throws IOException {
        var locked = new LocalBatchStore(state()).open();
        locked.close();
        assertThrows(IOException.class, locked::readAttemptHistory);
    }

    private Path state() {
        return directory.resolve("état privé");
    }

    private String activeGeneration() throws IOException {
        return readProperties(state().resolve("batch.properties")).getProperty("batch.generation");
    }

    private Path rowFile(String generation) {
        return state().resolve("row-" + generation + "-0.properties");
    }

    private static Properties readProperties(Path path) throws IOException {
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(path)) {
            properties.load(reader);
        }
        return properties;
    }

    private static void writeProperties(Path path, Properties properties) throws IOException {
        try (var writer = Files.newBufferedWriter(path)) {
            properties.store(writer, null);
        }
    }

    private StoredBatch batch() {
        Path sourcePath = directory.resolve("sources").resolve("forme secrète.mov");
        Path targetRoot = directory.resolve("sorties");
        Path outputPath = targetRoot.resolve("Été-av1.mkv");
        var source = new FileIdentity(sourcePath, Optional.of("device/file"), 5000,
                RECORDED_AT, RECORDED_AT.minus(Duration.ofHours(1)));
        var ready = new Entry(sourcePath, Optional.of(source), Optional.of(targetRoot),
                Optional.of(outputPath), Optional.empty());
        var blocked = new Entry(directory.resolve("indisponible.mkv"), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.of(Problem.SOURCE_UNAVAILABLE));
        return new StoredBatch(UUID.randomUUID(), 97, new BatchPlan(List.of(ready, blocked)),
                List.of(emptyRow(Phase.PENDING), emptyRow(Phase.BLOCKED)));
    }

    private StoredBatch batchWithVerifiedOutputExcluded() {
        var inherited = batch();
        var ready = inherited.plan().entries().getFirst();
        Path source = directory.resolve("sources/Été-déjà-vérifié.mkv");
        var identity = new FileIdentity(source, Optional.of("device/verified-output"), 3400, RECORDED_AT, RECORDED_AT);
        var excluded = new Entry(source, Optional.of(identity), ready.outputRoot(),
                ready.outputRoot().map(path -> path.resolve("Été-déjà-vérifié-av1.mkv")),
                Optional.of(Problem.VERIFIED_OUTPUT_EXCLUDED));
        return new StoredBatch(inherited.id(), inherited.targetVmaf(), new BatchPlan(List.of(ready, excluded)),
                inherited.rows());
    }

    private static StoredRow verifiedRow(StoredBatch batch, Phase phase) {
        var output = batch.plan().entries().getFirst().destination().orElseThrow();
        var result = new Av1ConversionResult(output, batch.targetVmaf(), 38, Optional.of(new BigDecimal("98.51")),
                5000, 3400, Optional.empty(), false);
        return new StoredRow(phase, Optional.of(result), Optional.of(SOURCE_HASH), Optional.of(OUTPUT_HASH),
                Optional.empty());
    }

    private static StoredRow emptyRow(Phase phase) {
        return new StoredRow(phase, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static StoredAttempt attempt(StoredBatch batch) {
        var tools = new EncodingToolStatus(Optional.of("  =1+1"), Optional.of("n8.1.4"), true, true);
        var source = new VideoInfo("h264", 1280, 720, "yuv420p", Optional.of(Duration.ofSeconds(4)), 5000);
        var score = new BigDecimal("98.51");
        var metric = new VmafMeasurement("vmaf_v0.6.1", "3.0.0", score, Coverage.FULL_FILE, OptionalLong.of(80));
        var attempt = new EncodingAttempt(Coverage.FULL_FILE, 38, OptionalInt.of(8), Duration.ofMillis(1600),
                Outcome.PASSED, Optional.empty(), Optional.of(score), Optional.of(metric),
                OptionalLong.of(5000), OptionalLong.of(3400), Map.of(MediaCheck.TRACKS, CheckResult.PASSED));
        return new StoredAttempt(batch.id(), 0, batch.targetVmaf(), RECORDED_AT, tools, Optional.of(SOURCE_HASH),
                Optional.of(source), attempt);
    }

    private static StoredAttempt observedAttempt(StoredBatch batch, Instant date, Coverage scope, Outcome outcome,
                                                  String reason, String scoreText) {
        return observedAttempt(batch, date, scope, outcome, reason, scoreText, OptionalLong.of(80),
                Optional.of(chromaEvidence()));
    }

    private static ChromaMeasurement chromaEvidence() {
        return new ChromaMeasurement(80, new BigDecimal("41.25"), new BigDecimal("39.50"));
    }

    private static StoredAttempt observedAttempt(StoredBatch batch, Instant date, Coverage scope, Outcome outcome,
                                                  String reason, String scoreText, OptionalLong expectedFrameCount,
                                                  Optional<ChromaMeasurement> chroma) {
        var tools = new EncodingToolStatus(Optional.of("8.1.4"), Optional.of("8.1.4"), true, true);
        var details = new VideoInfo.Details("High", Optional.of(new BigDecimal("25.000")), "progressive",
                "bt709", "bt709", "bt709", "tv", "", new VideoInfo.DisplayData(List.of(), OptionalInt.empty(), List.of()),
                List.of(), 0);
        var source = new VideoInfo("h264", 1280, 720, "yuv420p", Optional.of(Duration.ofSeconds(4)), 5000,
                Optional.of(details));
        var score = new BigDecimal(scoreText);
        var metric = new VmafMeasurement("vmaf", "vmaf_v0.6.1", score, scope, OptionalLong.of(80));
        var attempt = new EncodingAttempt(scope, 38, OptionalInt.of(8), Duration.ofMillis(1600), outcome,
                Optional.ofNullable(reason), Optional.of(score), Optional.of(metric),
                OptionalLong.of(5000), OptionalLong.of(3400),
                Map.of(MediaCheck.READABILITY, CheckResult.PASSED, MediaCheck.DIMENSIONS, CheckResult.PASSED,
                        MediaCheck.TIMELINE, CheckResult.PASSED, MediaCheck.COLOR, CheckResult.PASSED,
                        MediaCheck.TRACKS, CheckResult.PASSED), Optional.of("svt-av1-420-lp4-v1"),
                expectedFrameCount, chroma);
        return new StoredAttempt(batch.id(), 0, batch.targetVmaf(), date, tools, Optional.of(SOURCE_HASH),
                Optional.of(source), attempt, batch.audioMode(), batch.videoTreatment().lut().isPresent());
    }

    private void verifyLockFromAnotherProcess(boolean held) throws Exception {
        String program = File.separatorChar == '\\' ? "java.exe" : "java";
        String java = Path.of(System.getProperty("java.home"), "bin", program).toString();
        String implementation = Path.of(LocalBatchStore.class.getProtectionDomain().getCodeSource().getLocation()
                .toURI()).toString();
        String tests = Path.of(LockCheck.class.getProtectionDomain().getCodeSource().getLocation()
                .toURI()).toString();
        var process = new ProcessBuilder(java, "-cp", implementation + File.pathSeparator + tests,
                LockCheck.class.getName(), state().toString()).redirectErrorStream(true).start();
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "Second lock process timed out");
            String report = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(held ? 3 : 0, process.exitValue(), report);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    public static final class LockCheck {
        public static void main(String[] args) throws IOException {
            try (var locked = new LocalBatchStore(Path.of(args[0])).open()) {
                locked.load();
            } catch (BatchStoreException failure) {
                if (failure.reason() == Reason.IN_USE) {
                    System.exit(3);
                }
                throw failure;
            }
        }
    }
}
