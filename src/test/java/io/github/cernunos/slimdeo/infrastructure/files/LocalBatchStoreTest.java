// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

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
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import io.github.cernunos.slimdeo.application.AttemptHistory.ProofPolicy;
import io.github.cernunos.slimdeo.application.Av1ConversionResult;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.BatchFiles.FileIdentity;
import io.github.cernunos.slimdeo.application.BatchPlan;
import io.github.cernunos.slimdeo.application.BatchPlan.Entry;
import io.github.cernunos.slimdeo.application.BatchPlan.Problem;
import io.github.cernunos.slimdeo.application.BatchStoreException;
import io.github.cernunos.slimdeo.application.BatchStoreException.Reason;
import io.github.cernunos.slimdeo.application.ChromaReport;
import io.github.cernunos.slimdeo.application.EncodingAttempt;
import io.github.cernunos.slimdeo.application.EncodingAttempt.Outcome;
import io.github.cernunos.slimdeo.application.EncodingToolStatus;
import io.github.cernunos.slimdeo.application.PassageReport;
import io.github.cernunos.slimdeo.application.StoredAttempt;
import io.github.cernunos.slimdeo.application.StoredBatch;
import io.github.cernunos.slimdeo.application.StoredRow;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;
import io.github.cernunos.slimdeo.application.VideoInfo;
import io.github.cernunos.slimdeo.application.VideoTreatment;
import io.github.cernunos.slimdeo.domain.ChromaMeasurement;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.CheckResult;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.MediaCheck;
import io.github.cernunos.slimdeo.domain.VmafMeasurement;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;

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
        assertEquals("3", data.getProperty("schema"));
        data.remove("batch.lut.sha256");
        try (var writer = Files.newBufferedWriter(snapshot)) {
            data.store(writer, null);
        }
        try (var locked = store.open()) {
            assertEquals(Reason.CORRUPT, assertThrows(BatchStoreException.class, locked::load).reason());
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
    void retainsAttemptEvidenceAfterDiscardAndNeverReplacesACsvExport() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        Path export = directory.resolve("mesures.csv");
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.record(attempt(batch));
            locked.discard();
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
                assertEquals(List.of("state.lock", "unrelated.properties", "workspaces"),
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
    void restoresComparableEvidenceAfterDiscardAndKeepsTheCsvContract() throws IOException {
        var store = new LocalBatchStore(state());
        var batch = batch();
        Path export = directory.resolve("essais.csv");
        try (var locked = store.open()) {
            locked.replace(batch);
            locked.record(attempt(batch));
            locked.record(observedAttempt(batch, RECORDED_AT, Coverage.FULL_FILE, Outcome.PASSED, null, "98.51"));
            locked.record(observedAttempt(batch, RECORDED_AT.plusSeconds(5), Coverage.FULL_FILE, Outcome.REJECTED,
                    "BELOW_QUALITY_TARGET", "96.999"));
            locked.discard();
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
                "bt709", "bt709", "bt709", "tv", List.of(), List.of(), 0);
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
