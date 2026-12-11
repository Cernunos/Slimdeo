// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MediaExecutablesTest {
    @Test
    void ignoresUnspecifiedAndRelativePathEntries() {
        var absent = new MediaExecutables(Optional.empty(), Optional.empty());

        assertEquals(absent, MediaExecutables.discover(null, false));
        assertEquals(absent, MediaExecutables.discover(":.:bin:", false));
        assertEquals(absent, MediaExecutables.discover(";.;bin;", true));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void selectsTheFirstExecutableFromAbsolutePosixPathEntries(@TempDir Path temp) throws Exception {
        Path first = Files.createDirectory(temp.resolve("first bin"));
        Path second = Files.createDirectory(temp.resolve("second bin"));
        Path ffmpeg = executable(first.resolve("ffmpeg"));
        executable(second.resolve("ffmpeg"));
        Path ffprobe = executable(second.resolve("ffprobe"));

        var tools = MediaExecutables.discover(".:" + first + ":" + second, false);

        assertEquals(new MediaExecutables(Optional.of(ffmpeg), Optional.of(ffprobe)), tools);
    }

    @Test
    void resolvesWindowsExecutableNamesFromQuotedPathEntries(@TempDir Path temp) throws Exception {
        Path toolsDirectory = Files.createDirectory(temp.resolve("media tools"));
        Path ffmpeg = executable(toolsDirectory.resolve("ffmpeg.exe"));
        Path ffprobe = executable(toolsDirectory.resolve("ffprobe.exe"));

        var tools = MediaExecutables.discover(".;\"" + toolsDirectory + "\"", true);

        assertEquals(new MediaExecutables(Optional.of(ffmpeg), Optional.of(ffprobe)), tools);
    }

    @Test
    void resolvesThePrivatePairFromAnAccentedPathWithoutSystemTools(@TempDir Path temp) throws Exception {
        Path install = Files.createDirectory(temp.resolve("Slimdeo installé"));
        Path ffmpeg = executable(install.resolve("ffmpeg.exe"));
        Path ffprobe = executable(install.resolve("ffprobe.exe"));

        var tools = MediaExecutables.resolve(install.toString(), null, true);

        assertEquals(new MediaExecutables(Optional.of(ffmpeg), Optional.of(ffprobe)), tools);
    }

    @Test
    void anIncompleteOrInvalidInstallationNeverUsesTheSystemTools(@TempDir Path temp) throws Exception {
        Path system = Files.createDirectory(temp.resolve("system"));
        Path ffmpeg = executable(system.resolve("ffmpeg.exe"));
        Path ffprobe = executable(system.resolve("ffprobe.exe"));
        Path install = Files.createDirectory(temp.resolve("private tools"));
        executable(install.resolve("ffmpeg.exe"));
        Files.createDirectory(install.resolve("ffprobe.exe"));
        String path = system.toString();
        var missing = new MediaExecutables(Optional.empty(), Optional.empty());

        assertEquals(new MediaExecutables(Optional.of(ffmpeg), Optional.of(ffprobe)),
                MediaExecutables.resolve(null, path, true));
        assertEquals(missing, MediaExecutables.resolve(install.toString(), path, true));
        assertEquals(missing, MediaExecutables.resolve("private tools", path, true));
        assertEquals(missing, MediaExecutables.resolve("", path, true));
    }

    private static Path executable(Path target) throws IOException {
        Path java = Path.of(ProcessHandle.current().info().command().orElseThrow());
        return Files.copy(java, target, StandardCopyOption.COPY_ATTRIBUTES).toRealPath();
    }
}
