// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.batch.BatchActionException;
import cernunos.slimdeo.application.batch.BatchOutcome.Outcome;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.DurableAv1Batch;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.infrastructure.files.BatchCrashWorker.Fixture;

import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchUpgradeCompatibilityTest {
    private static final UUID BETA_BATCH = UUID.fromString("00c959a6-5363-4528-b898-138d090d8fc6");
    private static final String BETA_FIXTURES = "/legacy/v0.1.6-beta.1/";

    @TempDir
    Path directory;

    private final LocalBatchFiles files = new LocalBatchFiles();

    @Test
    void resumesAndArchivesAReleasedBatchWithoutInventingHistoricalProof() throws Exception {
        var fixture = writeBetaState();
        var controller = fixture.controller(Optional.empty());
        var approved = controller.restore().orElseThrow();
        assertEquals(BETA_BATCH, approved.id());
        assertEquals(95, approved.targetVmaf());
        assertEquals(AudioMode.FLAC, approved.audioMode());
        assertEquals(VideoTreatment.PRESERVE, approved.videoTreatment());
        assertEquals(List.of(0, 1, 2), approved.executionOrder());
        assertEquals(List.of(State.PUBLISHED, State.NOT_RUN, State.NOT_RUN), states(approved));
        assertTrue(approved.resumable());

        var old = approved.updates().getFirst();
        var measured = old.result().orElseThrow();
        assertEquals(new BigDecimal("96.749824"), measured.vmafScore().orElseThrow());
        assertEquals(PublishedOutputStatus.MATCHES, old.outputStatus().orElseThrow());
        assertTrue(measured.publicationReceipt().isEmpty());
        assertEquals(1, approved.outcome().overall().quality().proofUnknown());
        assertEquals(0, approved.outcome().overall().quality().proofComplete());
        assertFalse(Files.exists(fixture.encodes()));

        var sources = approved.plan().entries().stream().map(entry -> entry.source()).toList();
        var sourceHashes = hashes(sources);
        Path legacyOutput = measured.destination();
        String legacyHash = files.sha256(legacyOutput);
        Path occupied = approved.plan().entries().getLast().destination().orElseThrow();
        Files.writeString(occupied, "independently occupied", CREATE_NEW);
        var processed = new ArrayList<Integer>();
        controller.resume(BETA_BATCH, update -> {
            if (update.state() == State.PUBLISHED || update.state() == State.CONFLICT) {
                processed.add(update.index());
            }
        });

        var completed = controller.restore().orElseThrow();
        assertSameApproval(approved, completed);
        assertEquals(List.of(State.PUBLISHED, State.PUBLISHED, State.CONFLICT), states(completed));
        assertEquals(List.of(1, 2), processed);
        assertFalse(completed.resumable());
        assertEquals(old, completed.updates().getFirst());
        var renewed = completed.updates().get(1).result().orElseThrow();
        assertEquals(95, renewed.targetVmaf());
        assertEquals(AudioMode.FLAC, renewed.publicationReceipt().orElseThrow().recipe().audioMode());
        assertEquals(1, completed.outcome().overall().quality().proofUnknown());
        assertEquals(1, completed.outcome().overall().quality().proofComplete());
        assertEquals(List.of("encoded"), Files.readAllLines(fixture.encodes()));
        assertEquals(legacyHash, files.sha256(legacyOutput));
        assertEquals("independently occupied", Files.readString(occupied));

        String activeReport = export(controller, "active.json");
        controller.archive(BETA_BATCH);
        var reopened = fixture.controller(Optional.empty());
        var archived = reopened.restoreArchived(BETA_BATCH);
        assertTrue(reopened.restore().isEmpty());
        assertEquals(List.of(BETA_BATCH), reopened.history().stream().map(entry -> entry.id()).toList());
        assertSameApproval(completed, archived);
        assertEquals(states(completed), states(archived));
        assertEquals(completed.outcome(), archived.outcome());
        assertEquals(activeReport, export(reopened, "archived.json"));
        assertTrue(activeReport.contains("\"publication_proof_status\": \"UNKNOWN\""));
        assertTrue(activeReport.contains("\"publication_proof_status\": \"COMPLETE\""));

        assertAvailabilityAndRetry(reopened, archived, legacyHash, sources.getFirst());
        assertEquals(sourceHashes, hashes(sources));
        assertEquals("independently occupied", Files.readString(occupied));
        var privateValues = new ArrayList<>(sourceHashes);
        sources.forEach(path -> privateValues.add(path.getFileName().toString()));
        approved.rowIds().forEach(id -> privateValues.add(id.toString()));
        privateValues.addAll(List.of(legacyOutput.getFileName().toString(), legacyHash, BETA_BATCH.toString()));
        for (String privateValue : privateValues) {
            assertFalse(activeReport.contains(privateValue), "The shareable report exposes a private value");
        }
    }

    private void assertAvailabilityAndRetry(DurableAv1Batch controller, Snapshot archived, String legacyHash,
                                            Path source) throws Exception {
        var historical = archived.updates().getFirst().result().orElseThrow();
        Path output = historical.destination();
        byte[] replacement = Files.readAllBytes(output);
        replacement[0] ^= 1;
        Path saved = Files.move(output, directory.resolve("preserved-publication.mkv"));
        Files.write(output, replacement, CREATE_NEW);

        var replaced = controller.restoreArchived(BETA_BATCH);
        var first = replaced.updates().getFirst();
        assertEquals(State.PUBLISHED, first.state());
        assertEquals(PublishedOutputStatus.REPLACED, first.outputStatus().orElseThrow());
        assertEquals(historical, first.result().orElseThrow());
        assertEquals(1, replaced.outcome().count(Outcome.REPLACED));
        assertEquals(1, replaced.outcome().overall().savings().available());
        assertEquals(archived.outcome().overall().quality(), replaced.outcome().overall().quality());
        String replacedReport = export(controller, "replaced.json");
        assertTrue(replacedReport.contains("\"output_status\": \"REPLACED\""));
        assertTrue(replacedReport.contains("\"complete_proof_unknown\": 1"));
        assertTrue(replacedReport.contains("\"complete_proof_recorded\": 1"));

        Path displayedReport = directory.resolve("displayed.json");
        controller.exportDiagnosticReport(archived, displayedReport);
        String fromDisplay = Files.readString(displayedReport);
        assertTrue(fromDisplay.contains("\"output_status_basis\": \"DISPLAYED_SNAPSHOT\""));
        assertTrue(fromDisplay.contains("\"output_status\": \"MATCHES\""));
        assertFalse(fromDisplay.contains("\"output_status\": \"REPLACED\""));

        UUID rowId = archived.rowIds().getFirst();
        var blocked = assertThrows(BatchActionException.class, () -> controller.openPublished(BETA_BATCH, rowId));
        assertEquals(BatchActionException.Reason.OUTPUT_REPLACED, blocked.reason());
        var retry = controller.prepareRetry(BETA_BATCH, List.of(rowId));
        assertEquals(BETA_BATCH, retry.originBatchId());
        assertEquals(List.of(rowId), retry.rowIds());
        assertEquals(List.of(source), retry.sources());
        assertEquals(95, retry.targetVmaf());
        assertEquals(AudioMode.FLAC, retry.audioMode());
        assertEquals(legacyHash, files.sha256(saved));
        assertEquals(Files.size(saved), Files.size(output));
        assertFalse(legacyHash.equals(files.sha256(output)));
    }

    private Fixture writeBetaState() throws IOException, InterruptedException {
        var fixture = new Fixture(directory.toRealPath());
        Path originals = Files.createDirectory(fixture.source().getParent());
        Path outputs = Files.createDirectory(fixture.outputDirectory());
        Path state = Files.createDirectory(fixture.state());
        var approved = betaProperties("schema-2-approved.properties");
        int count = Integer.parseInt(approved.getProperty("batch.rows"));
        for (int index = 0; index < count; index++) {
            bindTemporaryMedia(approved, originals, outputs, index);
        }
        var published = betaProperties("schema-2-published-row.properties");
        Path output = outputs.resolve(published.getProperty("row.result.path"));
        byte[] content = new byte[Integer.parseInt(published.getProperty("row.result.candidateBytes"))];
        Files.write(output, content, CREATE_NEW);
        published.setProperty("row.result.path", output.toString());
        published.setProperty("row.outputSha256", files.sha256(output));
        published.setProperty("row.sourceSha256", files.sha256(Path.of(approved.getProperty("0.entry.source"))));
        writeProperties(state.resolve("batch.properties"), approved);
        writeProperties(state.resolve("row-" + approved.getProperty("batch.generation") + "-0.properties"), published);
        return fixture;
    }

    private void bindTemporaryMedia(Properties approved, Path originals, Path outputs, int index)
            throws IOException, InterruptedException {
        String prefix = index + ".entry.";
        int size = Integer.parseInt(approved.getProperty(prefix + "identity.bytes"));
        byte[] content = new byte[size];
        content[0] = (byte) (index + 1);
        Path source = Files.write(originals.resolve(approved.getProperty(prefix + "source")), content, CREATE_NEW);
        var identity = files.sourceIdentity(source).orElseThrow();
        var destination = outputs.resolve(approved.getProperty(prefix + "destination"));
        approved.setProperty(prefix + "source", source.toString());
        approved.setProperty(prefix + "destination", destination.toString());
        approved.setProperty(prefix + "outputRoot", outputs.toString());
        approved.setProperty(prefix + "identity.path", identity.canonicalPath().toString());
        approved.setProperty(prefix + "identity.created", identity.createdAt().toString());
        approved.setProperty(prefix + "identity.modified", identity.lastModifiedAt().toString());
        approved.remove(prefix + "identity.key");
        identity.fileKey().ifPresent(key -> approved.setProperty(prefix + "identity.key", key));
    }

    private static Properties betaProperties(String name) throws IOException {
        var properties = new Properties();
        var input = Objects.requireNonNull(BatchUpgradeCompatibilityTest.class.getResourceAsStream(BETA_FIXTURES + name));
        try (var reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }

    private static void writeProperties(Path path, Properties properties) throws IOException {
        try (var writer = Files.newBufferedWriter(path, CREATE_NEW)) {
            properties.store(writer, null);
        }
    }

    private static void assertSameApproval(Snapshot expected, Snapshot actual) {
        assertEquals(expected.id(), actual.id());
        assertEquals(expected.rowIds(), actual.rowIds());
        assertEquals(expected.executionOrder(), actual.executionOrder());
        assertEquals(expected.plan(), actual.plan());
        assertEquals(expected.targetVmaf(), actual.targetVmaf());
        assertEquals(expected.audioMode(), actual.audioMode());
        assertEquals(expected.videoTreatment(), actual.videoTreatment());
    }

    private static List<State> states(Snapshot snapshot) {
        return snapshot.updates().stream().map(Update::state).toList();
    }

    private String export(DurableAv1Batch controller, String name) throws IOException, InterruptedException {
        Path path = directory.resolve(name);
        controller.exportDiagnosticReport(BETA_BATCH, path);
        return Files.readString(path);
    }

    private List<String> hashes(List<Path> paths) throws IOException, InterruptedException {
        var results = new ArrayList<String>();
        for (Path path : paths) {
            results.add(files.sha256(path));
        }
        return results;
    }
}
