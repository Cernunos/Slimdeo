// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.power;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@EnabledOnOs(OS.LINUX)
class LinuxSleepInhibitorTest {
    @TempDir
    Path directory;

    @Test
    void aPrivateSessionConnectionReleasesTheRequestOnCloseAndProcessDeath() throws Exception {
        requirePeer();
        var fixture = directory.resolve("awake-peer.py");
        try (var source = LinuxSleepInhibitorTest.class.getResourceAsStream("/power/gnome-session-peer.py")) {
            Files.copy(source, fixture);
        }
        var command = new ArrayList<>(List.of("dbus-run-session", "--", "/usr/bin/python3", fixture.toString()));
        command.addAll(probeCommand());
        runProbe(new ProcessBuilder(command), directory.resolve("native-proof.txt"), 40);
    }

    @Test
    void aMissingDesktopSessionLeavesSleepProtectionUnavailable() throws Exception {
        var command = new ArrayList<>(probeCommand());
        command.add("no session bus");
        var worker = new ProcessBuilder(command);
        worker.environment().remove("DBUS_SESSION_BUS_ADDRESS");
        var output = directory.resolve("headless-proof.txt");
        runProbe(worker, output, 6);
        assertEquals("unavailable", Files.readString(output).strip());
    }

    private static List<String> probeCommand() {
        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        return List.of(java, "--enable-native-access=ALL-UNNAMED", "-cp", classpath, Probe.class.getName());
    }

    private static void runProbe(ProcessBuilder builder, Path output, int timeoutSeconds)
            throws InterruptedException, IOException {
        var worker = builder.redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(worker.waitFor(timeoutSeconds, TimeUnit.SECONDS), () -> "D-Bus probe timed out: " + read(output));
            assertEquals(0, worker.exitValue(), () -> read(output));
        } finally {
            stopIfRunning(worker);
        }
    }

    private void requirePeer() throws InterruptedException {
        var output = directory.resolve("peer-check.txt");
        String failure;
        try {
            var probe = new ProcessBuilder("dbus-run-session", "--", "/usr/bin/python3", "-c",
                    "from gi.repository import Gio").redirectErrorStream(true)
                    .redirectOutput(output.toFile()).start();
            try {
                if (probe.waitFor(5, TimeUnit.SECONDS) && probe.exitValue() == 0) {
                    return;
                }
                failure = read(output);
            } finally {
                stopIfRunning(probe);
            }
        } catch (IOException unavailable) {
            failure = unavailable.toString();
        }
        var message = "A private session bus and the Python GIO test peer are required: " + failure;
        if (Boolean.getBoolean("slimdeo.requireLinuxPowerPeer")) {
            throw new AssertionError(message);
        }
        assumeTrue(false, message);
    }

    private static void stopIfRunning(Process worker) {
        if (worker.isAlive()) {
            worker.descendants().forEach(ProcessHandle::destroyForcibly);
            worker.destroyForcibly();
        }
    }

    private static String read(Path output) {
        try {
            return Files.readString(output);
        } catch (IOException error) {
            return error.toString();
        }
    }

    public static final class Probe {
        public static void main(String[] args) throws Exception {
            var request = new LinuxSleepInhibitor().acquire(args[0]);
            System.out.println(request.isPresent() ? "accepted" : "unavailable");
            if (request.isPresent()) {
                System.in.read();
                request.orElseThrow().close();
                request.orElseThrow().close();
                System.out.println("closed");
                System.in.read();
            }
        }
    }
}
