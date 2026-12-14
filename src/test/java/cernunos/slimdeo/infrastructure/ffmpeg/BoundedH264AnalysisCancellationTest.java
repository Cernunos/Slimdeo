// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
@EnabledOnOs(OS.LINUX)
class BoundedH264AnalysisCancellationTest {
    private static final String INPUT = "source-longue.mp4";
    private static final String EXTRACT_PID = "extract.pid";
    private static final String CANCEL = "cancel-analysis";
    @TempDir
    Path directory;

    @Test
    void stopsTheNativeExcerptAndCleansThePrivateAnalysisWorkspace() throws Exception {
        var files = new LocalBatchFiles();
        Path source = new BoundedH264TestMedia(directory).video(INPUT, BoundedH264TestMedia.FRAME_RATE);
        String inputHash = files.sha256(source);
        Path occupied = Files.writeString(directory.resolve("source-longue-av1.mkv"), "Previous export");
        String occupiedHash = files.sha256(occupied);
        Path scratch = Files.createDirectory(directory.resolve("analysis-temp"));
        Process worker = startWorker(scratch);
        try {
            ProcessHandle extraction = awaitLiveExtraction(worker);
            Files.createFile(directory.resolve(CANCEL));

            assertTrue(worker.waitFor(15, TimeUnit.SECONDS), "Cancelling analysis did not stop its native work");
            assertEquals(0, worker.exitValue(), () -> workerLog());
            assertFalse(extraction.isAlive(), "The native process must stop with the analysis");
        } finally {
            worker.descendants().forEach(ProcessHandle::destroyForcibly);
            worker.destroyForcibly();
        }
        try (var contents = Files.list(scratch)) {
            assertEquals(List.of(), contents.filter(path -> path.getFileName().toString()
                    .startsWith("slimdeo-analysis-")).toList());
        }
        assertEquals(inputHash, files.sha256(source));
        assertEquals(occupiedHash, files.sha256(occupied));
    }

    private Process startWorker(Path scratch) throws IOException {
        Path binaries = Files.createDirectory(directory.resolve("bin"));
        Path wrapper = Files.writeString(binaries.resolve("ffmpeg"), """
                #!/bin/sh
                previous=
                for argument do
                  if [ "$previous" = '-c:v' ] && [ "$argument" = 'ffv1' ]; then
                    printf '%s\\n' "$$" > "$SLIMDEO_TEST_EXTRACT_PID"
                    exec "$SLIMDEO_TEST_REAL_FFMPEG" -readrate 0.1 "$@"
                  fi
                  previous="$argument"
                done
                exec "$SLIMDEO_TEST_REAL_FFMPEG" "$@"
                """);
        Files.setPosixFilePermissions(wrapper, PosixFilePermissions.fromString("rwx------"));
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var worker = new ProcessBuilder(java, "-Djava.io.tmpdir=" + scratch, "-cp", classPath,
                Worker.class.getName(), directory.toString());
        var executables = MediaExecutables.installed();
        Path realFfmpeg = executables.ffmpeg().orElseThrow();
        Path realFfprobe = executables.ffprobe().orElseThrow();
        var environment = worker.environment();
        environment.put("PATH", String.join(File.pathSeparator, binaries.toString(),
                realFfprobe.getParent().toString(), environment.getOrDefault("PATH", "")));
        environment.put("SLIMDEO_TEST_REAL_FFMPEG", realFfmpeg.toString());
        environment.put("SLIMDEO_TEST_EXTRACT_PID", directory.resolve(EXTRACT_PID).toString());
        return worker.redirectErrorStream(true).redirectOutput(directory.resolve("worker.log").toFile()).start();
    }

    private ProcessHandle awaitLiveExtraction(Process worker) throws Exception {
        Path marker = directory.resolve(EXTRACT_PID);
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (worker.isAlive() && System.nanoTime() < deadline) {
            if (Files.exists(marker)) {
                String pid = Files.readString(marker).strip();
                if (!pid.isEmpty()) {
                    var extraction = ProcessHandle.of(Long.parseLong(pid)).filter(ProcessHandle::isAlive);
                    if (extraction.isPresent()) {
                        return extraction.orElseThrow();
                    }
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("The live excerpt process was not observed. " + workerLog());
    }

    private String workerLog() {
        try {
            return Files.readString(directory.resolve("worker.log"));
        } catch (IOException failure) {
            return failure.getMessage();
        }
    }

    public static final class Worker {
        public static void main(String[] args) throws Exception {
            Path root = Path.of(args[0]);
            Thread analyzer = Thread.currentThread();
            var watcher = Thread.ofVirtual().start(() -> awaitCancellation(root.resolve(CANCEL), analyzer));
            try {
                var files = new LocalBatchFiles();
                var plan = new PlanAv1Batch(files).plan(new BatchRequest(List.of(root.resolve(INPUT)),
                        List.of(), Optional.empty(), false, "-av1"));
                new AnalyzeAv1Batch(BoundedH264AnalysisIntegrationTest.converter(), files)
                        .analyze(plan, 95, AudioMode.AUTO, ignored -> { });
                throw new AssertionError("Cancelling the active analysis must interrupt the use case");
            } catch (InterruptedException cancelled) {
                // The worker exits only after the interrupted analysis has closed its workspace.
            } finally {
                watcher.interrupt();
            }
        }

        private static void awaitCancellation(Path message, Thread analyzer) {
            try {
                while (Files.notExists(message)) {
                    Thread.sleep(10);
                }
                analyzer.interrupt();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
