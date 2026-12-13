// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MediaCommandsTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @TempDir
    Path directory;

    @Test
    void countsBinaryOutputAtTheLimit() throws Exception {
        int size = 1_500_001;
        assertEquals(size, MediaCommands.countOutput(directory, outputCommand(size), TIMEOUT, size));
        assertEquals(0, MediaCommands.countOutput(directory, outputCommand(0), TIMEOUT, 0));
    }

    @Test
    void refusesToReturnATruncatedCount() throws Exception {
        assertThrows(IOException.class, () -> MediaCommands.countOutput(directory, outputCommand(8193), TIMEOUT, 8192));
    }

    @Test
    void hashesAllBinaryOutputBeyondTheCapturedTextLimit() throws Exception {
        int size = 1_500_001;
        var digest = MediaCommands.hashOutput(directory, outputCommand(size), TIMEOUT);

        assertEquals(size, digest.bytes());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(new byte[size])),
                digest.sha256());
    }

    private static List<String> outputCommand(int size) throws Exception {
        String program = File.separatorChar == '\\' ? "java.exe" : "java";
        var executable = Path.of(System.getProperty("java.home"), "bin", program);
        var classes = Path.of(BinaryOutput.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return List.of(executable.toString(), "-cp", classes.toString(), BinaryOutput.class.getName(), Integer.toString(size));
    }

    public static final class BinaryOutput {
        public static void main(String[] args) {
            byte[] block = new byte[4096];
            int remaining = Integer.parseInt(args[0]);
            while (remaining > 0) {
                int length = Math.min(remaining, block.length);
                System.out.write(block, 0, length);
                remaining -= length;
            }
        }
    }
}
