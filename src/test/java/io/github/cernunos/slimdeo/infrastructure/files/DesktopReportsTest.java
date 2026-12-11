// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DesktopReportsTest {
    @TempDir
    Path directory;

    @Test
    void keepsReportsSeparateFromTheStateDirectoryAndRefusesToReplaceThem() throws IOException {
        Path state = Files.createDirectory(directory.resolve("État"));
        assertThrows(IOException.class,
                () -> DesktopReports.requireNew(state.resolve("batch.properties"), Optional.of(state)));

        Path report = DesktopReports.requireNew(directory.resolve("reçu.txt"), Optional.of(state));
        DesktopReports.write(report, Map.of("status", "ready"));
        assertThrows(FileAlreadyExistsException.class,
                () -> DesktopReports.write(report, Map.of("status", "different")));
        assertEquals("status=ready\n", Files.readString(report));
    }
}
