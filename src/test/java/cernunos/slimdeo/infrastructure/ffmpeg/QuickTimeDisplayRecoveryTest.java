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
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.ConvertAv1Batch;
import cernunos.slimdeo.application.batch.DurableAv1Batch;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.files.LocalBatchStore;

import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.sha256;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
@EnabledOnOs(OS.LINUX)
class QuickTimeDisplayRecoveryTest {
    private static final String INPUT = "recadrage.mov";
    private static final String OUTPUT = "recadrage-av1.mkv";
    private static final String REMUX_PID = "remux.pid";
    private static final String CANCEL = "cancel-remux";

    @TempDir
    Path directory;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancelsTheNativeRemuxThenResumesTheSameVerifiedRow(boolean fractionalCadence) throws Exception {
        var fixture = new QuickTimeVariableTestMedia(directory);
        Path source = fractionalCadence
                ? fixture.fractionalSource(INPUT, QuickTimeVariableTestMedia.FractionalVariant.TIE_EVEN)
                : fixture.source(INPUT, QuickTimeVariableTestMedia.Variant.VARIABLE);
        Path occupied = Files.writeString(directory.resolve("destination occupée.mkv"), "Destination to preserve");
        byte[] sourceDigest = sha256(source);
        byte[] occupiedDigest = sha256(occupied);
        Path state = directory.resolve("state");
        Path output = directory.resolve(OUTPUT);
        Process worker = startWorker();
        Properties approved;
        try {
            ProcessHandle activeRemux = waitForRemux(worker);
            approved = new Properties();
            try (var input = Files.newInputStream(state.resolve("batch.properties"))) {
                approved.load(input);
            }
            Files.createFile(directory.resolve(CANCEL));
            assertTrue(worker.waitFor(20, TimeUnit.SECONDS), "Cancellation did not stop the worker");
            assertEquals(0, worker.exitValue(), () -> workerLog());
            assertFalse(activeRemux.isAlive());
        } finally {
            worker.destroyForcibly();
        }
        assertFalse(Files.exists(output));
        assertClean(directory, ".slimdeo-", "");
        assertClean(state.resolve("workspaces"), "workspace-", ".properties");

        var application = controller(directory);
        var interrupted = application.restore().orElseThrow();
        assertTrue(interrupted.resumable());
        assertEquals(approved.getProperty("batch.id"), interrupted.id().toString());
        assertEquals(approved.getProperty("0.entry.id"), interrupted.rowIds().getFirst().toString());
        assertEquals(ConvertAv1Batch.State.INTERRUPTED, interrupted.updates().getFirst().state());
        application.resume(interrupted.id(), ignored -> { });
        var resumed = application.restore().orElseThrow();

        assertEquals(interrupted.id(), resumed.id());
        assertEquals(interrupted.rowIds(), resumed.rowIds());
        assertEquals(ConvertAv1Batch.State.PUBLISHED, resumed.updates().getFirst().state(), resumed::toString);
        assertTrue(Files.size(output) < Files.size(source));
        assertArrayEquals(sourceDigest, sha256(source));
        assertArrayEquals(occupiedDigest, sha256(occupied));
        assertClean(directory, ".slimdeo-", "");
        assertClean(state.resolve("workspaces"), "workspace-", ".properties");
    }

    private Process startWorker() throws IOException {
        Path binaries = Files.createDirectory(directory.resolve("bin"));
        Path wrapper = Files.writeString(binaries.resolve("ffmpeg"), """
                #!/bin/sh
                raster=no
                copy=no
                previous=
                for argument do
                  case "$argument" in */raster-*.mp4) raster=yes ;; esac
                  if [ "$previous" = '-c:v' ] && [ "$argument" = 'copy' ]; then copy=yes; fi
                  previous="$argument"
                done
                # Slow down the real remux so the native process can be observed before cancellation.
                if [ "$raster" = yes ] && [ "$copy" = yes ]; then
                  printf '%s\\n' "$$" > "$SLIMDEO_TEST_REMUX_PID"
                  exec "$SLIMDEO_TEST_REAL_FFMPEG" -readrate 0.1 "$@"
                fi
                exec "$SLIMDEO_TEST_REAL_FFMPEG" "$@"
                """);
        Files.setPosixFilePermissions(wrapper, PosixFilePermissions.fromString("rwx------"));
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var builder = new ProcessBuilder(java, "-cp", classPath, Worker.class.getName(), directory.toString());
        Path realFfmpeg = MediaExecutables.installed().ffmpeg().orElseThrow();
        Path realFfprobe = MediaExecutables.installed().ffprobe().orElseThrow();
        var environment = builder.environment();
        environment.put("PATH", String.join(File.pathSeparator,
                binaries.toString(), realFfprobe.getParent().toString(), environment.getOrDefault("PATH", "")));
        environment.put("SLIMDEO_TEST_REAL_FFMPEG", realFfmpeg.toString());
        environment.put("SLIMDEO_TEST_REMUX_PID", directory.resolve(REMUX_PID).toString());
        return builder.redirectErrorStream(true).redirectOutput(directory.resolve("worker.log").toFile()).start();
    }

    private ProcessHandle waitForRemux(Process worker) throws Exception {
        Path marker = directory.resolve(REMUX_PID);
        long deadline = System.nanoTime() + Duration.ofMinutes(2).toNanos();
        while (worker.isAlive() && System.nanoTime() < deadline) {
            if (Files.exists(marker)) {
                String pid = Files.readString(marker).strip();
                if (!pid.isEmpty()) {
                    var child = ProcessHandle.of(Long.parseLong(pid)).filter(ProcessHandle::isAlive);
                    if (child.isPresent() && nativeProcessRecorded(pid)) {
                        return child.orElseThrow();
                    }
                }
            }
            Thread.sleep(5);
        }
        throw new AssertionError("No live native remux was observed. " + workerLog());
    }

    private boolean nativeProcessRecorded(String pid) throws IOException {
        try (var roots = Files.list(directory)) {
            for (Path workspace : roots.filter(Files::isDirectory).filter(path -> nameStarts(path, ".slimdeo-")).toList()) {
                Path marker = workspace.resolve(".media-command");
                if (Files.isRegularFile(marker) && Files.readString(marker).equals("starting\n" + pid)) {
                    try (var files = Files.list(workspace)) {
                        return files.anyMatch(path -> nameStarts(path, "candidate-") && Files.isRegularFile(path));
                    }
                }
            }
        }
        return false;
    }

    private static void assertClean(Path parent, String prefix, String suffix) throws IOException {
        try (Stream<Path> entries = Files.list(parent)) {
            assertTrue(entries.noneMatch(path -> nameStarts(path, prefix) && path.getFileName().toString().endsWith(suffix)));
        }
    }

    private static boolean nameStarts(Path path, String prefix) {
        return path.getFileName().toString().startsWith(prefix);
    }

    private String workerLog() {
        try {
            return Files.readString(directory.resolve("worker.log"));
        } catch (IOException failure) {
            return failure.getMessage();
        }
    }

    private static DurableAv1Batch controller(Path directory) {
        var files = new LocalBatchFiles();
        return new DurableAv1Batch(new ConvertAv1Batch(new TimedMetadataTestMedia(directory).converter(), files), files,
                new Ffprobe(), new LocalBatchStore(directory.resolve("state")));
    }

    public static final class Worker {
        public static void main(String[] args) throws Exception {
            Path root = Path.of(args[0]);
            Thread converter = Thread.currentThread();
            var watcher = Thread.ofVirtual().start(() -> awaitCancellation(root.resolve(CANCEL), converter));
            try {
                var plan = new PlanAv1Batch(new LocalBatchFiles()).plan(new BatchRequest(List.of(root.resolve(INPUT)),
                        List.of(), Optional.empty(), false, "-av1"));
                controller(root).start(plan, 95, AudioMode.AUTO, ignored -> { });
            } finally {
                watcher.interrupt();
            }
        }

        private static void awaitCancellation(Path message, Thread converter) {
            try {
                while (Files.notExists(message)) {
                    Thread.sleep(5);
                }
                converter.interrupt();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
