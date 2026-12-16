// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.bootstrap;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class DesktopLauncherFailureTest {
    @TempDir Path directory;

    @Test
    void occupiedSmokeReportFailsBeforeToolkitWithoutHangingOrReplacingEvidence() throws Exception {
        Path state = directory.resolve("state");
        Path report = Files.writeString(directory.resolve("occupied.txt"), "preserve");
        Path output = directory.resolve("process-output.txt");
        Path java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java");
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var process = new ProcessBuilder(java.toString(), "-cp", classpath, SlimdeoLauncher.class.getName(),
                "--state-dir=" + state, "--smoke-window=" + report)
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "Expected controlled early process exit");
            assertEquals(1, process.exitValue());
            assertTrue(Files.readString(output).contains("Slimdeo: Desktop initialization failed"));
            assertEquals("preserve", Files.readString(report));
            String receipt = Files.readString(state.resolve("launch-checkpoint.json"));
            assertTrue(receipt.contains("\"status\": \"FAILED\""));
            assertFalse(receipt.contains(directory.toString()));
            assertFalse(Files.exists(state.resolve("restore-checkpoint.json")));
            assertFalse(Files.exists(state.resolve("execution-checkpoint.json")));
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }
}
