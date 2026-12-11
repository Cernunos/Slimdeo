// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** Machine-readable receipts for installed-app smoke tests and explicit local maintenance. */
public final class DesktopReports {
    private DesktopReports() {
    }

    public static Path requireNew(Path report, Optional<Path> stateDirectory) throws IOException {
        if (Files.exists(report, LinkOption.NOFOLLOW_LINKS)) {
            throw new FileAlreadyExistsException(report.toString());
        }
        if (!Files.isDirectory(report.getParent())) {
            throw new IOException("Report folder does not exist: " + report.getParent());
        }
        Path parent = report.getParent().toRealPath();
        Path state = stateDirectory.orElseGet(LocalBatchStore::defaultDirectory).toAbsolutePath().normalize();
        if (parent.startsWith(state) || (Files.isDirectory(state) && parent.startsWith(state.toRealPath()))) {
            throw new IOException("Choose a report path outside the Slimdeo state directory");
        }
        return parent.resolve(report.getFileName());
    }

    public static void write(Path report, Map<String, String> fields) throws IOException {
        String text = fields.entrySet().stream()
                .map(field -> field.getKey() + "=" + field.getValue().replace('\r', ' ').replace('\n', ' '))
                .collect(Collectors.joining("\n", "", "\n"));
        Files.writeString(report, text, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }
}
