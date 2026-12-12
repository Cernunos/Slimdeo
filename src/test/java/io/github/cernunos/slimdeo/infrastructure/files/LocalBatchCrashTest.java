// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import io.github.cernunos.slimdeo.application.ConvertAv1Batch.State;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;
import io.github.cernunos.slimdeo.infrastructure.files.BatchCrashWorker.Cut;
import io.github.cernunos.slimdeo.infrastructure.files.BatchCrashWorker.Fixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static io.github.cernunos.slimdeo.infrastructure.files.BatchCrashWorker.SCORE;
import static io.github.cernunos.slimdeo.infrastructure.files.BatchCrashWorker.TARGET;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        assertTrue(recovered.resumable());
        assertEquals(TARGET, recovered.targetVmaf());
        assertPreserved(crashedWorkspace);
        application.resume(recovered.id(), update -> { });

        var finished = application.restore().orElseThrow();
        assertFalse(finished.resumable());
        assertEquals(State.PUBLISHED, finished.updates().getFirst().state());
        var report = finished.updates().getFirst().result().orElseThrow();
        assertEquals(SCORE, report.vmafScore().orElseThrow());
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
