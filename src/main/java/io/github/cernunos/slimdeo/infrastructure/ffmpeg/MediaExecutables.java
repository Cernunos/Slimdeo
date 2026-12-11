// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;

/** Fixed executable paths shared by diagnosis, inspection and conversion. */
public record MediaExecutables(Optional<Path> ffmpeg, Optional<Path> ffprobe) {
    private static final MediaExecutables INSTALLED = discover(System.getenv("PATH"), File.separatorChar == '\\');

    public static MediaExecutables installed() {
        return INSTALLED;
    }

    static MediaExecutables discover(String searchPath, boolean windows) {
        return new MediaExecutables(find(searchPath, "ffmpeg", windows), find(searchPath, "ffprobe", windows));
    }

    private static Optional<Path> find(String searchPath, String tool, boolean windows) {
        if (searchPath == null) {
            return Optional.empty();
        }
        String fileName = windows ? tool + ".exe" : tool;
        String separator = windows ? ";" : ":";
        for (String entry : searchPath.split(separator, -1)) {
            String directory = windows && entry.length() > 1 && entry.startsWith("\"") && entry.endsWith("\"")
                    ? entry.substring(1, entry.length() - 1) : entry;
            try {
                Path path = Path.of(directory);
                if (!path.isAbsolute()) {
                    continue;
                }
                Path executable = path.resolve(fileName);
                if (Files.isRegularFile(executable) && Files.isExecutable(executable)) {
                    return Optional.of(executable.toRealPath());
                }
            } catch (IOException | InvalidPathException inaccessibleEntry) {
                // Continue looking in the other PATH entries.
            }
        }
        return Optional.empty();
    }
}
