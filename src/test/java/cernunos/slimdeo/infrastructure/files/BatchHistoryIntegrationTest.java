// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.batch.BatchActionException;
import cernunos.slimdeo.application.batch.BatchHistory;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.BatchStoreException;
import cernunos.slimdeo.application.batch.ConvertAv1Batch;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.DurableAv1Batch;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.Av1Encoder;
import cernunos.slimdeo.application.conversion.Av1Verifier;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.CrfSearchTrace;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.conversion.PassagePreview;
import cernunos.slimdeo.application.conversion.PassageReport;
import cernunos.slimdeo.application.desktop.DesktopFiles;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PassageQuality;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchHistoryIntegrationTest {
    private static final BigDecimal SCORE = new BigDecimal("98.5");
    private static final Duration DURATION = Duration.ofSeconds(2);
    private static final long FRAMES = 50;
    private static final String CANDIDATE_BYTES = "verified candidate";
    private static final String FOREIGN_BYTES = "existing movie by another process";

    @TempDir
    Path sandbox;

    private final LocalBatchFiles files = new LocalBatchFiles();
    private final List<Path> encoded = new ArrayList<>();
    private Path state;
    private Path sources;
    private Path outputs;

    @BeforeEach
    void initializePaths() throws IOException {
        state = sandbox.resolve("état local");
        sources = Files.createDirectory(sandbox.resolve("originaux"));
        outputs = Files.createDirectory(sandbox.resolve("sorties vérifiées"));
    }

    @Test
    void reopensMultipleReportsAndDeletesOnlyTheChosenArchive() throws Exception {
        var firstSource = source("01 – première vidéo");
        var secondSource = source("02 – deuxième vidéo");
        var activeSource = source("03 – lot actif");
        var controller = controller();
        var first = publish(controller, firstSource);
        var second = publish(controller, secondSource);
        var active = publish(controller, activeSource);

        var restarted = controller();
        assertEquals(active.id(), restarted.restore().orElseThrow().id());
        var history = restarted.history();
        assertEquals(List.of(second.id(), first.id()), history.stream().map(BatchHistory.Entry::id).toList());
        assertEquals(firstSource.getFileName().toString(), history.getLast().firstSourceName());
        assertEquals(1, history.getLast().count(Phase.PUBLISHED));
        assertEquals(first.rowIds(), restarted.restoreArchived(first.id()).rowIds());
        var historicalResult = restarted.restoreArchived(first.id()).updates().getFirst().result();
        assertEquals(first.updates().getFirst().result(), historicalResult);
        var restoredTrace = historicalResult.orElseThrow().searchTrace().orElseThrow();
        assertEquals(List.of(CrfSearchTrace.Phase.EXCERPTS, CrfSearchTrace.Phase.FULL_FILE),
                restoredTrace.attempts().stream().map(CrfSearchTrace.Attempt::phase).toList());

        Path originalExport = sandbox.resolve("export d’origine.csv");
        restarted.export(originalExport);
        var exportBefore = Files.readAllBytes(originalExport);
        Path firstOutput = first.plan().entries().getFirst().destination().orElseThrow();
        Path secondOutput = second.plan().entries().getFirst().destination().orElseThrow();
        Path activeOutput = active.plan().entries().getFirst().destination().orElseThrow();
        var protectedFiles = List.of(firstSource, secondSource, activeSource, firstOutput, secondOutput, activeOutput);
        var originalHashes = hashes(protectedFiles);

        assertThrows(IOException.class, () -> restarted.deleteArchived(active.id()));
        restarted.deleteArchived(first.id());
        assertThrows(IOException.class, () -> restarted.restoreArchived(first.id()));
        assertEquals(List.of(second.id()), restarted.history().stream().map(BatchHistory.Entry::id).toList());
        assertEquals(active.id(), restarted.restore().orElseThrow().id());
        assertEquals(second.rowIds(), restarted.restoreArchived(second.id()).rowIds());
        assertThrows(FileAlreadyExistsException.class, () -> restarted.export(originalExport));
        Path exportedAfterRemoval = sandbox.resolve("export après retrait.csv");
        restarted.export(exportedAfterRemoval);
        assertArrayEquals(exportBefore, Files.readAllBytes(originalExport));
        assertArrayEquals(exportBefore, Files.readAllBytes(exportedAfterRemoval));
        assertEquals(originalHashes, hashes(protectedFiles));

        restarted.purgeAttempts();
        var noAttempts = assertThrows(BatchStoreException.class,
                () -> restarted.export(sandbox.resolve("aucun essai.csv")));
        assertEquals(BatchStoreException.Reason.NO_ATTEMPTS, noAttempts.reason());
        assertEquals(active.id(), restarted.restore().orElseThrow().id());
        assertEquals(second.id(), restarted.restoreArchived(second.id()).id());
        assertArrayEquals(exportBefore, Files.readAllBytes(originalExport));
        assertEquals(originalHashes, hashes(protectedFiles));
    }

    @Test
    void opensAnArchivedRowByIdentityAndRevalidatesItsProofAtTheAction() throws Exception {
        Path firstSource = source("01 – à laisser fermé");
        Path selectedSource = source("02 – à ouvrir");
        var desktop = new DesktopSpy();
        var controller = controller(Optional.empty(), desktop);
        var batch = plan(List.of(firstSource, selectedSource), outputs, "-av1");
        controller.start(batch, 97, update -> { });
        var archived = controller.restore().orElseThrow();
        controller.archive(archived.id());
        assertTrue(controller.restore().isEmpty());
        UUID row = archived.rowIds().get(1);
        Path selectedOutput = batch.entries().get(1).destination().orElseThrow();

        var restarted = controller(Optional.empty(), desktop);
        assertThrows(IOException.class, () -> restarted.openPublished(archived.id(), UUID.randomUUID()));
        restarted.openSource(archived.id(), row);
        restarted.openPublished(archived.id(), row);
        restarted.showDestinationFolder(archived.id(), row);
        assertEquals(List.of(selectedSource.toRealPath(), selectedOutput), desktop.videos);
        assertEquals(List.of(selectedOutput.getParent()), desktop.folders);
        assertTrue(Files.isSameFile(outputs, desktop.folders.getFirst()));
        var passage = restarted.comparePublished(archived.id(), row, (source, output, report, position) -> {
            assertEquals(selectedSource.toRealPath(), source);
            assertEquals(selectedOutput, output);
            return new PassagePreview.Comparison(Duration.ZERO, new byte[] {1}, new byte[] {2});
        }, PassagePreview.Position.START);
        assertArrayEquals(new byte[] {2}, passage.outputPng());

        Path removedSource = Files.move(selectedSource, sources.resolve("source déplacée.mkv"));
        restarted.openPublished(archived.id(), row);
        var sourceUnavailable = assertThrows(BatchActionException.class, () -> restarted.openSource(archived.id(), row));
        assertEquals(BatchActionException.Reason.SOURCE_UNAVAILABLE, sourceUnavailable.reason());
        Files.move(removedSource, selectedSource);

        Path previousOutput = Files.move(selectedOutput, outputs.resolve("sortie d’origine déplacée.mkv"));
        var missing = assertThrows(BatchActionException.class, () -> restarted.openPublished(archived.id(), row));
        assertEquals(BatchActionException.Reason.OUTPUT_MISSING, missing.reason());
        String replacement = "x".repeat(CANDIDATE_BYTES.length());
        Files.writeString(selectedOutput, replacement, CREATE_NEW);
        String sourceHash = files.sha256(selectedSource);
        var changed = assertThrows(BatchActionException.class, () -> restarted.openPublished(archived.id(), row));
        assertEquals(BatchActionException.Reason.OUTPUT_REPLACED, changed.reason());
        assertThrows(IOException.class, () -> restarted.comparePublished(archived.id(), row,
                (source, output, report, position) -> {
                    throw new AssertionError("A changed output must not reach the preview");
                }, PassagePreview.Position.START));
        var historical = restarted.restoreArchived(archived.id()).updates().get(1);
        assertEquals(State.PUBLISHED, historical.state());
        assertEquals(Optional.of(PublishedOutputStatus.REPLACED), historical.outputStatus());
        assertEquals(List.of(selectedSource.toRealPath(), selectedOutput, selectedOutput), desktop.videos);
        assertEquals(sourceHash, files.sha256(selectedSource));
        assertEquals(replacement, Files.readString(selectedOutput));
        assertEquals(CANDIDATE_BYTES, Files.readString(previousOutput));
    }

    @Test
    void retriesOnlySelectedRowsAndPreservesAnOutputThatAppearsDuringEncoding() throws Exception {
        Path firstBlocked = source("01 – sortie occupée");
        Path published = source("02 – autre vidéo");
        Path lastBlocked = source("03 – sortie occupée");
        var controller = controller();
        Files.writeString(outputs.resolve("01 – sortie occupée-av1.mkv"), FOREIGN_BYTES, CREATE_NEW);
        Files.writeString(outputs.resolve("03 – sortie occupée-av1.mkv"), FOREIGN_BYTES, CREATE_NEW);
        var batch = plan(List.of(firstBlocked, published, lastBlocked), outputs, "-av1");
        assertEquals(1, batch.readyCount());
        controller.start(batch, 97, update -> { });
        var original = controller.restore().orElseThrow();
        controller.archive(original.id());
        UUID firstRow = original.rowIds().getFirst();
        UUID publishedRow = original.rowIds().get(1);
        UUID lastRow = original.rowIds().getLast();

        var restarted = controller();
        var ineligible = assertThrows(BatchActionException.class,
                () -> restarted.prepareRetry(original.id(), List.of(publishedRow)));
        assertEquals(BatchActionException.Reason.RETRY_INELIGIBLE, ineligible.reason());
        var single = restarted.prepareRetry(original.id(), List.of(firstRow));
        assertEquals(List.of(firstBlocked), single.sources());
        var retry = restarted.prepareRetry(original.id(), List.of(lastRow, firstRow));
        assertEquals(Set.of(firstBlocked, lastBlocked), Set.copyOf(retry.sources()));
        assertEquals(2, retry.sources().size());
        assertEquals(original.id(), retry.originBatchId());
        assertEquals(Set.of(lastRow, firstRow), Set.copyOf(retry.rowIds()));
        assertEquals(original.targetVmaf(), retry.targetVmaf());
        assertEquals(original.audioMode(), retry.audioMode());
        assertEquals(original.videoTreatment(), retry.videoTreatment());
        assertEquals(List.of(published.toRealPath()), encoded);
        assertTrue(restarted.restore().isEmpty());

        var corrected = Files.createDirectory(sandbox.resolve("destinations corrigées"));
        var next = plan(retry.sources(), corrected, "-nouveau");
        var unrelated = plan(List.of(published), corrected, "-nouveau");
        var selectionChanged = assertThrows(BatchActionException.class,
                () -> restarted.startRetry(retry, unrelated, 95, retry.audioMode(), retry.videoTreatment(),
                        update -> { }));
        assertEquals(BatchActionException.Reason.RETRY_SELECTION_CHANGED, selectionChanged.reason());
        assertTrue(restarted.restore().isEmpty());
        assertEquals(List.of(published.toRealPath()), encoded);
        Path race = corrected.resolve("03 – sortie occupée-nouveau.mkv");
        Path successful = corrected.resolve("01 – sortie occupée-nouveau.mkv");
        var protectedFiles = List.of(firstBlocked, published, lastBlocked,
                outputs.resolve("01 – sortie occupée-av1.mkv"), outputs.resolve("03 – sortie occupée-av1.mkv"));
        var hashesBefore = hashes(protectedFiles);
        var running = controller(Optional.of(new Collision(lastBlocked.toRealPath(), race)), new DesktopSpy());
        running.startRetry(retry, next, 95, retry.audioMode(), retry.videoTreatment(), update -> { });

        var completed = running.restore().orElseThrow();
        assertEquals(95, completed.targetVmaf());
        assertEquals(Optional.of(original.id()), completed.retryOf());
        var actualStates = completed.updates().stream().map(update -> update.state()).toList();
        assertEquals(2, actualStates.size());
        for (int index = 0; index < next.entries().size(); index++) {
            State expected = next.entries().get(index).source().equals(lastBlocked) ? State.CONFLICT : State.PUBLISHED;
            assertEquals(expected, actualStates.get(index));
        }
        assertEquals(Set.of(firstBlocked.toRealPath(), lastBlocked.toRealPath()),
                Set.copyOf(encoded.subList(1, encoded.size())));
        assertEquals(3, encoded.size());
        assertEquals(FOREIGN_BYTES, Files.readString(race));
        assertEquals(CANDIDATE_BYTES, Files.readString(successful));
        assertEquals(hashesBefore, hashes(protectedFiles));
        assertEquals(original.rowIds(), running.restoreArchived(original.id()).rowIds());
        assertEquals(original.updates().getFirst().result(),
                running.restoreArchived(original.id()).updates().getFirst().result());
        running.archive(completed.id());
        assertEquals(Optional.of(original.id()), controller().restoreArchived(completed.id()).retryOf());
    }

    @Test
    void requiresTheSameSourceAgainWhenApprovingARetryForAMissingOutput() throws Exception {
        Path input = source("vidéo à retrouver");
        var controller = controller();
        var original = publish(controller, input);
        controller.archive(original.id());
        Path output = original.plan().entries().getFirst().destination().orElseThrow();
        Path movedOutput = Files.move(output, outputs.resolve("ancienne sortie déplacée.mkv"));
        UUID row = original.rowIds().getFirst();
        var retry = controller.prepareRetry(original.id(), List.of(row));
        assertEquals(List.of(input), retry.sources());

        var next = plan(retry.sources(), outputs, "-reprise");
        byte[] replacement = new byte[(int) Files.size(input)];
        Files.write(input, replacement);
        var changed = assertThrows(BatchActionException.class,
                () -> controller.startRetry(retry, next, retry.targetVmaf(), retry.audioMode(),
                        retry.videoTreatment(), update -> { }));
        assertEquals(BatchActionException.Reason.SOURCE_CHANGED, changed.reason());
        assertTrue(controller.restore().isEmpty());
        assertFalse(Files.exists(next.entries().getFirst().destination().orElseThrow()));
        assertArrayEquals(replacement, Files.readAllBytes(input));
        assertEquals(CANDIDATE_BYTES, Files.readString(movedOutput));
        assertEquals(original.rowIds(), controller.restoreArchived(original.id()).rowIds());
        assertEquals(1, encoded.size());
    }

    @Test
    void migratesLegacyRowIdentitiesAndKeepsThePublishedOverlay() throws Exception {
        Path first = source("ancien état");
        Path second = source("ligne à reprendre");
        UUID batchId = UUID.randomUUID();
        var batch = plan(List.of(first, second), outputs, "-av1");
        Path legacyOutput = batch.entries().getFirst().destination().orElseThrow();
        Files.writeString(legacyOutput, CANDIDATE_BYTES, CREATE_NEW);
        writeLegacyState(batchId, batch, legacyOutput);

        var initial = controller().restore().orElseThrow();
        assertEquals(batchId, initial.id());
        assertEquals(List.of(State.PUBLISHED, State.NOT_RUN),
                initial.updates().stream().map(update -> update.state()).toList());
        assertEquals(2, Set.copyOf(initial.rowIds()).size());
        assertTrue(initial.resumable());
        assertEquals(SCORE, initial.updates().getFirst().result().orElseThrow().vmafScore().orElseThrow());
        assertTrue(initial.updates().getFirst().result().orElseThrow().passage().isEmpty());
        var reopened = controller();
        assertEquals(initial.rowIds(), reopened.restore().orElseThrow().rowIds());
        var unfinished = assertThrows(BatchStoreException.class,
                () -> reopened.prepareRetry(batchId, List.of(initial.rowIds().getLast())));
        assertEquals(BatchStoreException.Reason.UNFINISHED, unfinished.reason());
        reopened.archive(batchId);
        assertTrue(reopened.restore().isEmpty());
        var historical = controller().restoreArchived(batchId);
        assertFalse(historical.resumable());
        assertEquals(initial.rowIds(), historical.rowIds());
        assertEquals(initial.updates().getFirst().result(), historical.updates().getFirst().result());
        assertEquals(CANDIDATE_BYTES, Files.readString(legacyOutput));
        assertTrue(encoded.isEmpty());
    }

    @Test
    void restoresThePreviousReleasePassageAndComparesOnlyTheApprovedFiles() throws Exception {
        Path input = source("ancien passage").toRealPath();
        Path output = Files.writeString(outputs.resolve("ancien passage-av1.mkv"), CANDIDATE_BYTES, CREATE_NEW)
                .toRealPath();
        var protectedFiles = List.of(input, output);
        var before = hashes(protectedFiles);
        writePreviousPassageState();

        var reopened = controller();
        var restored = reopened.restore().orElseThrow();
        var update = restored.updates().getFirst();
        var passage = new PassageReport(new BigDecimal("99.77"), new BigDecimal("25.61"),
                Duration.ofSeconds(11), Duration.ofSeconds(1), 275, 25);
        assertEquals(State.PUBLISHED, update.state());
        assertEquals(Optional.of(PublishedOutputStatus.MATCHES), update.outputStatus());
        assertEquals(Optional.of(passage), update.result().orElseThrow().passage());

        var frame = new PassagePreview.Comparison(Duration.ofMillis(11_480), new byte[] {1}, new byte[] {2});
        PassagePreview preview = (approvedSource, approvedOutput, savedPassage, position) -> {
            assertEquals(input, approvedSource);
            assertEquals(output, approvedOutput);
            assertEquals(passage, savedPassage);
            assertEquals(PassagePreview.Position.MIDDLE, position);
            return frame;
        };
        var row = restored.rowIds().getFirst();
        assertEquals(frame, reopened.comparePublished(restored.id(), row, preview, PassagePreview.Position.MIDDLE));
        reopened.archive(restored.id());
        var history = controller();
        var archived = history.restoreArchived(restored.id());
        assertEquals(update, archived.updates().getFirst());
        assertEquals(frame, history.comparePublished(restored.id(), row, preview, PassagePreview.Position.MIDDLE));
        assertEquals(before, hashes(protectedFiles));
        assertTrue(encoded.isEmpty());

        Files.writeString(input, "x".repeat(Math.toIntExact(Files.size(input))));
        var changed = assertThrows(ConversionPreflightException.class,
                () -> history.comparePublished(restored.id(), row, (source, destination, report, position) -> {
                    throw new AssertionError("A changed source must not reach the preview");
                }, PassagePreview.Position.MIDDLE));
        assertEquals(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED, changed.reason());
        assertEquals(before.getLast(), files.sha256(output));
    }

    private void writePreviousPassageState() throws IOException {
        // Snapshot and row overlay written by LocalBatchStore at e660cbd, with a portable root.
        String root = sandbox.toRealPath().toString().replace('\\', '/');
        Files.createDirectory(state);
        Files.writeString(state.resolve("batch.properties"), """
                0.entry.destination=/fixture/sorties vérifiées/ancien passage-av1.mkv
                0.entry.id=13000001-0000-4000-8000-000000000022
                0.entry.identity.bytes=3072
                0.entry.identity.created=2026-07-14T10\\:24\\:37.418Z
                0.entry.identity.modified=2026-07-14T11\\:24\\:37.418Z
                0.entry.identity.path=/fixture/originaux/ancien passage.mkv
                0.entry.outputRoot=/fixture/sorties vérifiées
                0.entry.source=/fixture/originaux/ancien passage.mkv
                0.row.phase=PENDING
                batch.applyLut=false
                batch.audio=COPY
                batch.generation=50b9e8d4-58b1-4c8e-a32c-0a9325f73cf7
                batch.id=13000000-0000-4000-8000-000000000022
                batch.rows=1
                batch.target=97
                schema=4
                """.replace("/fixture", root), CREATE_NEW);
        Files.writeString(state.resolve("row-50b9e8d4-58b1-4c8e-a32c-0a9325f73cf7-0.properties"), """
                batch.id=13000000-0000-4000-8000-000000000022
                row.id=13000001-0000-4000-8000-000000000022
                row.index=0
                row.outputSha256=2b2db384108c2c72bbbe25613f9510519817d4f62aae0ebb325709c8e88c54eb
                row.phase=PUBLISHED
                row.result.candidateBytes=18
                row.result.cleanupWarning=false
                row.result.crf=32
                row.result.passage.duration=PT1S
                row.result.passage.firstFrame=275
                row.result.passage.frameCount=25
                row.result.passage.p5=99.77
                row.result.passage.start=PT11S
                row.result.passage.worst=25.61
                row.result.path=/fixture/sorties vérifiées/ancien passage-av1.mkv
                row.result.sourceBytes=3072
                row.result.target=97
                row.result.vmaf=97.51
                row.sourceSha256=72b2fa182564fe5beb86edb2dcd2e5cf9722162aec48916280b50711a8ff34be
                schema=4
                """.replace("/fixture", root), CREATE_NEW);
    }

    private DurableAv1Batch.Snapshot publish(DurableAv1Batch controller, Path input) throws Exception {
        var batch = plan(List.of(input), outputs, "-av1");
        controller.start(batch, 97, update -> { });
        var result = controller.restore().orElseThrow();
        assertEquals(State.PUBLISHED, result.updates().getFirst().state());
        var verified = result.updates().getFirst().result().orElseThrow();
        assertEquals(SCORE, verified.vmafScore().orElseThrow());
        assertTrue(verified.candidateBytes() < verified.sourceBytes());
        return result;
    }

    private List<String> hashes(List<Path> protectedFiles) throws IOException, InterruptedException {
        var values = new ArrayList<String>(protectedFiles.size());
        for (Path protectedFile : protectedFiles) {
            values.add(files.sha256(protectedFile));
        }
        return values;
    }

    private void writeLegacyState(UUID batchId, BatchPlan plan, Path output) throws IOException, InterruptedException {
        Files.createDirectory(state);
        UUID generation = UUID.randomUUID();
        var snapshot = new Properties();
        snapshot.setProperty("schema", "2");
        snapshot.setProperty("batch.id", batchId.toString());
        snapshot.setProperty("batch.generation", generation.toString());
        snapshot.setProperty("batch.target", "97");
        snapshot.setProperty("batch.audio", "COPY");
        snapshot.setProperty("batch.rows", "2");
        for (int index = 0; index < plan.entries().size(); index++) {
            var entry = plan.entries().get(index);
            var identity = entry.sourceIdentity().orElseThrow();
            String prefix = index + ".entry.";
            snapshot.setProperty(prefix + "source", entry.source().toString());
            snapshot.setProperty(prefix + "outputRoot", entry.outputRoot().orElseThrow().toString());
            snapshot.setProperty(prefix + "destination", entry.destination().orElseThrow().toString());
            snapshot.setProperty(prefix + "identity.path", identity.canonicalPath().toString());
            identity.fileKey().ifPresent(key -> snapshot.setProperty(prefix + "identity.key", key));
            snapshot.setProperty(prefix + "identity.bytes", Long.toString(identity.sizeBytes()));
            snapshot.setProperty(prefix + "identity.modified", identity.lastModifiedAt().toString());
            snapshot.setProperty(prefix + "identity.created", identity.createdAt().toString());
            snapshot.setProperty(index + ".row.phase", "PENDING");
        }
        try (var writer = Files.newBufferedWriter(state.resolve("batch.properties"), CREATE_NEW)) {
            snapshot.store(writer, null);
        }

        var row = new Properties();
        Path source = plan.entries().getFirst().source();
        row.setProperty("schema", "2");
        row.setProperty("batch.id", batchId.toString());
        row.setProperty("row.index", "0");
        row.setProperty("row.phase", "PUBLISHED");
        row.setProperty("row.sourceSha256", files.sha256(source));
        row.setProperty("row.outputSha256", files.sha256(output));
        row.setProperty("row.result.path", output.toString());
        row.setProperty("row.result.target", "97");
        row.setProperty("row.result.crf", "32");
        row.setProperty("row.result.vmaf", SCORE.toPlainString());
        row.setProperty("row.result.sourceBytes", Long.toString(Files.size(source)));
        row.setProperty("row.result.candidateBytes", Long.toString(Files.size(output)));
        row.setProperty("row.result.cleanupWarning", "false");
        try (var writer = Files.newBufferedWriter(state.resolve("row-" + generation + "-0.properties"), CREATE_NEW)) {
            row.store(writer, null);
        }
    }

    private Path source(String name) throws IOException {
        return Files.writeString(sources.resolve(name + ".mkv"), ("original " + name + "\n").repeat(128), CREATE_NEW);
    }

    private BatchPlan plan(List<Path> inputs, Path destinationDirectory, String suffix)
            throws IOException, InterruptedException {
        return new PlanAv1Batch(files).plan(new BatchRequest(inputs, List.of(), Optional.of(destinationDirectory),
                false, suffix));
    }

    private DurableAv1Batch controller() {
        return controller(Optional.empty(), new DesktopSpy());
    }

    private DurableAv1Batch controller(Optional<Collision> collision, DesktopFiles desktop) {
        var encoder = new Av1Encoder() {
            @Override
            public BigDecimal sampleScore(Path source, Duration duration, Path directory, int crf) {
                return SCORE;
            }

            @Override
            public void encode(Path source, Path candidate, int crf) throws IOException {
                encoded.add(source);
                Files.writeString(candidate, CANDIDATE_BYTES, CREATE_NEW);
                var concurrent = collision.filter(item -> item.source().equals(source));
                if (concurrent.isPresent()) {
                    Files.writeString(concurrent.orElseThrow().destination(), FOREIGN_BYTES, CREATE_NEW);
                }
            }
        };
        var verifier = new Av1Verifier() {
            @Override
            public Duration validateSource(Path source, Path directory) {
                return DURATION;
            }

            @Override
            public PublicationEvidence verify(Path source, Path candidate, Path directory) throws IOException {
                var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
                for (var check : MediaCheck.values()) {
                    checks.put(check, CheckResult.PASSED);
                }
                var passage = new PassageQuality(SCORE, SCORE, Duration.ZERO, Duration.ofMillis(200), 0, 5);
                var measurement = new VmafMeasurement("vmaf", "vmaf_v0.6.1", SCORE, Coverage.FULL_FILE,
                        OptionalLong.of(FRAMES), Optional.of(passage));
                var chroma = new ChromaMeasurement(FRAMES, BigDecimal.valueOf(42), BigDecimal.valueOf(42));
                return new PublicationEvidence(Files.size(source), Files.size(candidate), Optional.of(measurement),
                        checks, Optional.empty(), OptionalLong.of(FRAMES), Optional.of(chroma));
            }
        };
        var workspace = new LocalConversionWorkspace(Optional.of(state));
        var converter = new ConvertAv1(encoder, verifier, workspace,
                () -> new EncodingToolStatus(Optional.of("8.1.4"), Optional.of("8.1.4"), true, true));
        return new DurableAv1Batch(new ConvertAv1Batch(converter, files), files,
                path -> new VideoInfo("ffv1", 320, 180, "yuv420p", Optional.of(DURATION), Files.size(path)),
                new LocalBatchStore(state), desktop);
    }

    private record Collision(Path source, Path destination) { }

    private static final class DesktopSpy implements DesktopFiles {
        private final List<Path> videos = new ArrayList<>();
        private final List<Path> folders = new ArrayList<>();

        @Override
        public void openVideo(Path video) {
            videos.add(video);
        }

        @Override
        public void openFolder(Path folder) {
            folders.add(folder);
        }
    }
}
