// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.power;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@EnabledOnOs(OS.WINDOWS)
@Timeout(60)
class WindowsSleepInhibitorTest {
    @TempDir
    Path directory;

    @Test
    void acceptsARequestWithoutPowercfg() throws Exception {
        var request = new WindowsSleepInhibitor().acquire("Slimdeo – tâche en cours")
                .orElseThrow(() -> new AssertionError("PowerRequestSystemRequired was not accepted"));
        request.close();
        System.out.println("Windows PowerSetRequest accepted a SystemRequired request");
    }

    @Test
    void registersAndReleasesAProcessPowerRequest() throws Exception {
        String reason = "Slimdeo normal " + UUID.randomUUID();
        assertPowerRequest(reason, false, "before");
        var request = new WindowsSleepInhibitor().acquire(reason)
                .orElseThrow(() -> new AssertionError("PowerRequestSystemRequired was not accepted"));
        try (request) {
            assertPowerRequest(reason, true, "during");
        }
        assertPowerRequest(reason, false, "after close");
        request.close();
        assertPowerRequest(reason, false, "after repeated close");
    }

    @Test
    void simulatedSuspendReleasesTheRealPowerRequestBeforeWorkEnds() throws Exception {
        var notification = new AtomicReference<Runnable>();
        var unsubscriptions = new AtomicInteger();
        var invalidations = new AtomicInteger();
        var inhibitor = new WindowsSleepInhibitor(listener -> {
            notification.set(listener);
            return Optional.of(unsubscriptions::incrementAndGet);
        });
        String reason = "Slimdeo simulated suspend " + UUID.randomUUID();
        assertPowerRequest(reason, false, "before simulated suspend scenario");
        try (var request = inhibitor.acquire(reason, invalidations::incrementAndGet).orElseThrow()) {
            assertPowerRequest(reason, true, "working before simulated suspend");
            notification.get().run();
            assertPowerRequest(reason, false, "after simulated suspend during the same operation");
            notification.get().run();
            assertEquals(1, invalidations.get());
        }
        notification.get().run();
        assertEquals(1, invalidations.get());
        assertEquals(1, unsubscriptions.get());
        assertPowerRequest(reason, false, "after operation close and late notification");
    }

    @Test
    void leavesProtectionUnavailableWhenNotificationsCannotBeRegistered() throws Exception {
        var inhibitor = new WindowsSleepInhibitor(listener -> Optional.empty());
        assertTrue(inhibitor.acquire("Slimdeo without power notifications").isEmpty());
    }

    @Test
    void processExitReleasesThePowerRequestWithoutClose() throws Exception {
        String reason = "Slimdeo forced exit " + UUID.randomUUID();
        assertPowerRequest(reason, false, "before");
        var marker = directory.resolve("requested.txt");
        String java = Path.of(System.getProperty("java.home"), "bin", "java.exe").toString();
        String implementation = Path.of(WindowsSleepInhibitor.class.getProtectionDomain().getCodeSource()
                .getLocation().toURI()).toString();
        String tests = Path.of(Probe.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        var log = directory.resolve("worker.txt");
        var worker = new ProcessBuilder(java, "--enable-native-access=ALL-UNNAMED",
                "-cp", implementation + File.pathSeparator + tests, Probe.class.getName(), marker.toString(), reason)
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (worker.isAlive() && !Files.exists(marker) && System.nanoTime() - deadline < 0) {
                Thread.sleep(25);
            }
            assertTrue(worker.isAlive() && Files.exists(marker), () -> "Worker did not acquire the request. " + read(log));
            assertPowerRequest(reason, true, "during");
            assertTrue(worker.destroyForcibly().waitFor(10, TimeUnit.SECONDS), "Worker did not terminate");
            assertPowerRequest(reason, false, "after forced exit");
        } finally {
            if (worker.isAlive()) {
                worker.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
        }
    }

    private void assertPowerRequest(String reason, boolean present, String phase) throws Exception {
        String windows = System.getenv("SystemRoot");
        assumeTrue(windows != null, "SystemRoot unavailable");
        Path powercfg = Path.of(windows, "System32", "powercfg.exe");
        assumeTrue(Files.isRegularFile(powercfg), "powercfg unavailable");
        Path output = directory.resolve("requests.txt");
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        boolean observed;
        do {
            var process = new ProcessBuilder(powercfg.toString(), "/requests")
                    .redirectErrorStream(true).redirectOutput(output.toFile()).start();
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new AssertionError("powercfg /requests timed out");
            }
            assumeTrue(process.exitValue() == 0, "powercfg /requests unavailable with the runner's rights");
            observed = read(output).replace("\0", "").contains(reason);
            if (observed != present && System.nanoTime() - deadline < 0) {
                Thread.sleep(150);
            }
        } while (observed != present && System.nanoTime() - deadline < 0);
        System.out.printf("Windows power request (%s): %s%n", phase, observed ? "registered" : "absent");
        assertEquals(present, observed, phase);
    }

    private static String read(Path file) {
        try {
            return new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
        } catch (java.io.IOException unavailable) {
            throw new java.io.UncheckedIOException(unavailable);
        }
    }

    public static final class Probe {
        private Probe() {
        }

        public static void main(String[] args) throws Exception {
            var request = new WindowsSleepInhibitor().acquire(args[1]).orElseThrow();
            try {
                Files.createFile(Path.of(args[0]));
                System.in.read();
            } finally {
                request.close();
            }
        }
    }
}
