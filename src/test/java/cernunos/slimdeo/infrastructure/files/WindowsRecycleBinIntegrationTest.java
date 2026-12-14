// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.fail;

@EnabledOnOs(OS.WINDOWS)
@EnabledIfSystemProperty(named = "media.integration", matches = "true")
class WindowsRecycleBinIntegrationTest {
    // https://devblogs.microsoft.com/oldnewthing/20140421-00/?p=1183
    // https://devblogs.microsoft.com/oldnewthing/20110901-00/?p=9753
    private static final String RESTORE = """
            $ErrorActionPreference = 'Stop'
            $source = $env:SLIMDEO_RECYCLE_TEST_SOURCE
            $directory = [IO.Path]::GetDirectoryName($source)
            $name = [IO.Path]::GetFileName($source)
            $shell = New-Object -ComObject Shell.Application
            $trash = $shell.NameSpace(10)
            $exact = @($trash.Items() | Where-Object {
                $_.Name -ieq $name -and $_.ExtendedProperty('System.Recycle.DeletedFrom') -ieq $directory
            })
            if ($exact.Count -ne 1) {
                throw 'Expected exactly one synthetic item in the Recycle Bin.'
            }
            $exact[0].InvokeVerb('undelete')
            for ($attempt = 0; $attempt -lt 100; $attempt++) {
                if ([IO.File]::Exists($source)) { exit 0 }
                Start-Sleep -Milliseconds 100
            }
            throw 'The Recycle Bin did not restore the synthetic item.'
            """;

    @Test
    void recyclesAndRestoresOriginalBytes(@TempDir Path temp) throws Exception {
        Path source = temp.toRealPath().resolve("Slimdeo-test-original");
        byte[] content = {1, 2, 3, 4};
        Files.write(source, content);
        String digest = WorkspaceSource.sha256OfRegularFile(source);

        try {
            new LocalOriginalTrashFiles().moveToTrash(source, digest, () -> { });
            assertFalse(Files.exists(source));
        } finally {
            if (Files.notExists(source)) {
                restoreInShell(source, temp.resolve("recycle-restore.log"));
            }
        }

        assertArrayEquals(content, Files.readAllBytes(source));
    }

    private static void restoreInShell(Path source, Path transcript) throws Exception {
        var powershell = Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
        var command = Base64.getEncoder().encodeToString(RESTORE.getBytes(StandardCharsets.UTF_16LE));
        var builder = new ProcessBuilder(powershell.toString(), "-NoProfile", "-NonInteractive", "-Sta",
                "-EncodedCommand", command).redirectErrorStream(true).redirectOutput(transcript.toFile());
        builder.environment().put("SLIMDEO_RECYCLE_TEST_SOURCE", source.toString());
        var process = builder.start();
        try {
            if (!process.waitFor(25, TimeUnit.SECONDS)) {
                fail("Windows Shell did not complete the restoration");
            }
            assertEquals(0, process.exitValue(), () -> readTranscript(transcript));
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private static String readTranscript(Path transcript) {
        try {
            return Files.readString(transcript, StandardCharsets.ISO_8859_1);
        } catch (IOException unavailable) {
            return unavailable.toString();
        }
    }
}
