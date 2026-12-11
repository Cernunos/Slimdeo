// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Optional;

/** Fixed executable paths shared by diagnosis, inspection and conversion. */
public record MediaExecutables(Optional<Path> ffmpeg, Optional<Path> ffprobe) {
    private static final String BUNDLED_DIRECTORY = System.getProperty("slimdeo.media.dir");
    private static final MediaExecutables INSTALLED = resolve(BUNDLED_DIRECTORY, System.getenv("PATH"),
            File.separatorChar == '\\');

    public static MediaExecutables installed() {
        return INSTALLED;
    }

    public static boolean usesBundledTools() {
        return BUNDLED_DIRECTORY != null;
    }

    static MediaExecutables resolve(String bundledDirectory, String searchPath, boolean windows) {
        if (bundledDirectory == null) {
            return discover(searchPath, windows);
        }
        try {
            Path directory = Path.of(bundledDirectory);
            if (directory.isAbsolute() && Files.isDirectory(directory)) {
                Path root = directory.toRealPath();
                var ffmpeg = bundledExecutable(root.resolve(executableName("ffmpeg", windows)));
                var ffprobe = bundledExecutable(root.resolve(executableName("ffprobe", windows)));
                if (ffmpeg.isPresent() && ffprobe.isPresent()) {
                    return new MediaExecutables(ffmpeg, ffprobe);
                }
            }
        } catch (IOException | InvalidPathException | SecurityException inaccessibleBundle) {
            // An incomplete installation must never borrow a component from the host.
        }
        return new MediaExecutables(Optional.empty(), Optional.empty());
    }

    private static Optional<Path> bundledExecutable(Path candidate) throws IOException {
        if (!Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS) || !Files.isExecutable(candidate)) {
            return Optional.empty();
        }
        Path realPath = candidate.toRealPath();
        return candidate.getParent().equals(realPath.getParent()) ? Optional.of(realPath) : Optional.empty();
    }

    static MediaExecutables discover(String searchPath, boolean windows) {
        return new MediaExecutables(find(searchPath, "ffmpeg", windows), find(searchPath, "ffprobe", windows));
    }

    private static Optional<Path> find(String searchPath, String tool, boolean windows) {
        if (searchPath == null) {
            return Optional.empty();
        }
        String fileName = executableName(tool, windows);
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

    private static String executableName(String tool, boolean windows) {
        return windows ? tool + ".exe" : tool;
    }
}
