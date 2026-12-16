// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.BatchRequest.RowOptions;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.infrastructure.files.BatchCrashWorker.Cut;
import cernunos.slimdeo.infrastructure.files.BatchCrashWorker.Fixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static cernunos.slimdeo.infrastructure.files.BatchCrashWorker.SCORE;
import static cernunos.slimdeo.infrastructure.files.BatchCrashWorker.TARGET;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LocalBatchCrashTest {
    @TempDir
    Path directory;
    private Fixture fixture;
    private final LocalBatchFiles files = new LocalBatchFiles();
    private Path export;
    private Path foreignTemporary;
    private String sourceHash;
    private String exportHash;

    @BeforeEach
    void prepareIsolatedFiles() throws Exception {
        fixture = new Fixture(directory.toRealPath());
        Files.createDirectory(fixture.source().getParent());
        Files.writeString(fixture.source(), "untouched original\n".repeat(16));
        Files.createDirectory(fixture.outputDirectory());
        export = Files.writeString(fixture.outputDirectory().resolve("export conservé.csv"), "previous export");
        Path neighborhood = Files.createDirectory(fixture.outputDirectory().resolve(".slimdeo-3185573"));
        foreignTemporary = Files.writeString(neighborhood.resolve("keep.txt"), "foreign workspace");
        sourceHash = files.sha256(fixture.source());
        exportHash = files.sha256(export);
    }

    @ParameterizedTest
    @EnumSource(value = Cut.class, names = {"DURING_ENCODING", "BEFORE_LINK"})
    void processDeathBeforePublicationAllowsAnExplicitResume(Cut phase) throws Exception {
        if (phase == Cut.DURING_ENCODING) {
            System.out.printf("Abrupt process test on %s, file store %s%n", System.getProperty("os.name"),
                    Files.getFileStore(fixture.outputDirectory()).type());
        }
        Path crashedWorkspace = stopWorker(phase);
        assertTrue(Files.notExists(fixture.output(), LinkOption.NOFOLLOW_LINKS));
        var application = fixture.controller(Optional.empty());

        var recovered = application.restore().orElseThrow();

        assertEquals(State.INTERRUPTED, recovered.updates().getFirst().state());
        assertEquals(0, recovered.outcome().overall().quality().proofComplete());
        assertTrue(recovered.resumable());
        assertEquals(TARGET, recovered.targetVmaf());
        assertPreserved(crashedWorkspace);
        application.resume(recovered.id(), update -> { });

        var finished = application.restore().orElseThrow();
        assertFalse(finished.resumable());
        assertEquals(State.PUBLISHED, finished.updates().getFirst().state());
        var report = finished.updates().getFirst().result().orElseThrow();
        assertEquals(SCORE, report.vmafScore().orElseThrow());
        assertTrue(report.publicationReceipt().isPresent());
        assertTrue(report.candidateBytes() < report.sourceBytes());
        assertEquals("verified candidate", Files.readString(fixture.output()));
        assertEquals(2, Files.readAllLines(fixture.encodes()).size());
        assertPreserved(crashedWorkspace);
    }

    @Test
    void processDeathAfterTheLinkRecognizesTheSameFileWithoutReencoding() throws Exception {
        Path crashedWorkspace = stopWorker(Cut.AFTER_LINK);
        String outputHash = files.sha256(fixture.output());
        var application = fixture.controller(Optional.empty());

        var recovered = application.restore().orElseThrow();

        assertEquals(State.PUBLISHED, recovered.updates().getFirst().state());
        assertEquals(1, recovered.outcome().overall().quality().proofComplete());
        assertFalse(recovered.resumable());
        application.resume(recovered.id(), update -> { });
        assertEquals(outputHash, files.sha256(fixture.output()));
        assertEquals(List.of("encoded"), Files.readAllLines(fixture.encodes()));
        assertPreserved(crashedWorkspace);
    }

    @Test
    void processDeathLeavesAnIndependentlyOccupiedDestinationUntouched() throws Exception {
        Path crashedWorkspace = stopWorker(Cut.BEFORE_LINK);
        Files.writeString(fixture.output(), "created by a different program", CREATE_NEW);
        String foreignHash = files.sha256(fixture.output());
        var application = fixture.controller(Optional.empty());

        var recovered = application.restore().orElseThrow();

        assertEquals(State.CONFLICT, recovered.updates().getFirst().state());
        assertFalse(recovered.resumable());
        application.resume(recovered.id(), update -> { });
        assertEquals(foreignHash, files.sha256(fixture.output()));
        assertEquals(List.of("encoded"), Files.readAllLines(fixture.encodes()));
        assertPreserved(crashedWorkspace);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void preservesTheSameQueueAndPublishedOutputsWhenResumingAcrossVolumes(boolean separateVolumes) throws Exception {
        String diskRoot = System.getProperty("slimdeo.disk.testRoot", "");
        assumeTrue(!separateVolumes || !diskRoot.isBlank(), "A second test volume must be configured");
        Path root = separateVolumes ? Path.of(diskRoot).resolve("a") : fixture.root();
        Path secondFolder = Files.createTempDirectory(root, "suite-");
        Path removedFolder = Files.createDirectory(secondFolder.resolve("volume devenu inaccessible"));
        assertEquals(separateVolumes,
                !Files.getFileStore(fixture.outputDirectory()).equals(Files.getFileStore(secondFolder)));

        var sources = new ArrayList<Path>();
        sources.add(fixture.source());
        for (String name : List.of("interrompue", "occupée", "indisponible", "dernière")) {
            sources.add(Files.writeString(fixture.source().resolveSibling(name + ".mkv"), ("original " + name + "\n").repeat(8)));
        }
        var originals = hashes(sources);
        var second = inFolder(secondFolder);
        var overrides = Map.of(sources.get(1), second, sources.get(2), second, sources.get(3), inFolder(removedFolder),
                sources.get(4), second);
        var plan = new PlanAv1Batch(files).plan(new BatchRequest(sources, List.of(), Optional.of(fixture.outputDirectory()),
                false, "-av1", Set.of(), Optional.empty(), TARGET, Set.of(), overrides));
        var outputs = plan.entries().stream().map(entry -> entry.destination().orElseThrow()).toList();
        var order = List.of(0, 1, 2, 3, 4);
        assertEquals(5, plan.readyCount());
        var application = fixture.controller(Optional.empty());
        var processed = new ArrayList<Integer>();
        try {
            application.start(plan, TARGET, update -> {
                if (update.state() != State.RUNNING && update.state() != State.NOT_RUN) {
                    processed.add(update.index());
                }
                if (update.index() == 1 && update.step().orElse(null) == ConversionStage.VERIFYING) {
                    Thread.currentThread().interrupt();
                }
            });
        } finally {
            Thread.interrupted();
        }
        assertEquals(List.of(0, 1), processed);
        var restart = fixture.controller(Optional.empty());
        var paused = restart.restore().orElseThrow();
        assertEquals(order, paused.executionOrder());
        assertEquals(List.of(State.PUBLISHED, State.INTERRUPTED, State.NOT_RUN, State.NOT_RUN, State.NOT_RUN),
                paused.updates().stream().map(Update::state).toList());
        String publishedHash = files.sha256(outputs.getFirst());
        assertTrue(Files.notExists(outputs.get(1)));
        assertNoWorkspace(secondFolder);

        Path occupied = Files.writeString(outputs.get(2), "unrelated destination", CREATE_NEW);
        String occupiedHash = files.sha256(occupied);
        Files.move(removedFolder, removedFolder.resolveSibling("volume retiré"));
        processed.clear();
        restart.resume(paused.id(), update -> {
            if (update.state() != State.RUNNING && update.state() != State.NOT_RUN) {
                processed.add(update.index());
            }
        });

        var finished = restart.restore().orElseThrow();
        assertEquals(List.of(1, 2, 3, 4), processed);
        assertEquals(order, finished.executionOrder());
        assertEquals(paused.rowIds(), finished.rowIds());
        assertEquals(List.of(State.PUBLISHED, State.PUBLISHED, State.CONFLICT, State.FAILED, State.PUBLISHED),
                finished.updates().stream().map(Update::state).toList());
        var unavailable = assertInstanceOf(ConversionPreflightException.class,
                finished.updates().get(3).error().orElseThrow());
        assertEquals(ConversionPreflightException.Reason.DESTINATION_UNAVAILABLE, unavailable.reason());
        assertTrue(Files.notExists(removedFolder));
        assertEquals(originals, hashes(sources));
        assertEquals(publishedHash, files.sha256(outputs.getFirst()));
        assertEquals(occupiedHash, files.sha256(occupied));
        assertEquals(exportHash, files.sha256(export));
        assertEquals("foreign workspace", Files.readString(foreignTemporary));
        for (int index : List.of(0, 1, 4)) {
            var report = finished.updates().get(index).result().orElseThrow();
            assertEquals(SCORE, report.vmafScore().orElseThrow());
            assertTrue(report.candidateBytes() < report.sourceBytes());
        }
        assertEquals(List.of("encoded", "encoded", "encoded", "encoded"), Files.readAllLines(fixture.encodes()));
        assertNoWorkspace(secondFolder);
        System.out.printf("Interrupted queue on %d volume(s): %s, resumed %s%n", separateVolumes ? 2 : 1, order, processed);
    }

    private List<String> hashes(List<Path> paths) throws IOException, InterruptedException {
        var hashes = new ArrayList<String>();
        for (Path path : paths) {
            hashes.add(files.sha256(path));
        }
        return hashes;
    }

    private static RowOptions inFolder(Path directory) {
        return new RowOptions(Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(directory), Optional.empty());
    }

    private static void assertNoWorkspace(Path directory) throws IOException {
        try (var entries = Files.list(directory)) {
            assertTrue(entries.noneMatch(path -> path.getFileName().toString().startsWith(".slimdeo-")));
        }
    }

    private Path stopWorker(Cut phase) throws Exception {
        String program = File.separatorChar == '\\' ? "java.exe" : "java";
        String java = Path.of(System.getProperty("java.home"), "bin", program).toString();
        String implementation = Path.of(LocalBatchStore.class.getProtectionDomain().getCodeSource().getLocation()
                .toURI()).toString();
        String tests = Path.of(BatchCrashWorker.class.getProtectionDomain().getCodeSource().getLocation()
                .toURI()).toString();
        Process worker = new ProcessBuilder(java, "-cp", implementation + File.pathSeparator + tests,
                BatchCrashWorker.class.getName(), fixture.root().toString(), phase.name()).redirectErrorStream(true)
                .redirectOutput(fixture.workerLog().toFile()).start();
        try {
            awaitBoundary(worker);
            assertTrue(worker.destroyForcibly().waitFor(10, TimeUnit.SECONDS), "Worker did not terminate");
            assertNotEquals(0, worker.exitValue());
        } finally {
            if (worker.isAlive()) {
                worker.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
        }
        Path crashedWorkspace = Path.of(Files.readString(fixture.stagingPath()));
        assertEquals(fixture.outputDirectory(), crashedWorkspace.getParent());
        assertTrue(Files.isDirectory(crashedWorkspace, LinkOption.NOFOLLOW_LINKS));
        try (var stored = new LocalBatchStore(fixture.state()).open()) {
            Phase expected = phase == Cut.DURING_ENCODING ? Phase.RUNNING : Phase.PREPARED;
            assertEquals(expected, stored.load().orElseThrow().rows().getFirst().phase());
        }
        return crashedWorkspace;
    }

    private void awaitBoundary(Process worker) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (worker.isAlive() && !Files.exists(fixture.ready()) && System.nanoTime() - deadline < 0) {
            Thread.sleep(25);
        }
        assertTrue(worker.isAlive() && Files.exists(fixture.ready()), () -> "Worker did not reach the cut. " + workerLog());
    }

    private String workerLog() {
        try {
            return Files.readString(fixture.workerLog());
        } catch (IOException unavailable) {
            return unavailable.toString();
        }
    }

    private void assertPreserved(Path crashedWorkspace) throws Exception {
        assertTrue(Files.notExists(crashedWorkspace, LinkOption.NOFOLLOW_LINKS), "Owned working directory survived restore");
        assertEquals(sourceHash, files.sha256(fixture.source()));
        assertEquals(exportHash, files.sha256(export));
        assertEquals("foreign workspace", Files.readString(foreignTemporary));
    }
}
