// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LocalDesktopFilesTest {
    @TempDir
    Path directory;

    private final List<Path> opened = new ArrayList<>();
    private final LocalDesktopFiles desktop = new LocalDesktopFiles(file -> opened.add(file.toPath()));

    @Test
    void opensAFileAndAFolderWithSpacesAndAccents() throws IOException {
        Path folder = Files.createDirectory(directory.toRealPath().resolve("Sorties été"));
        Path video = Files.writeString(folder.resolve("Vidéo [2].MKV"), "verified bytes");

        desktop.openVideo(video);
        desktop.openFolder(folder);

        assertEquals(List.of(video, folder), opened);
        assertEquals("verified bytes", Files.readString(video));
    }

    @Test
    void rejectsMissingPathsWrongTypesAndUnapprovedPathForms() throws IOException {
        Path folder = directory.toRealPath();
        Path video = Files.createFile(folder.resolve("vidéo.mkv"));
        Path nested = Files.createDirectory(folder.resolve("sous-dossier"));

        assertThrows(IOException.class, () -> desktop.openVideo(folder));
        assertThrows(IOException.class, () -> desktop.openFolder(video));
        assertThrows(IOException.class, () -> desktop.openVideo(folder.resolve("absente.mkv")));
        assertThrows(IOException.class, () -> desktop.openFolder(folder.resolve("absent")));
        assertThrows(IOException.class, () -> desktop.openVideo(Path.of("vidéo.mkv")));
        assertThrows(IOException.class, () -> desktop.openVideo(nested.resolve("../vidéo.mkv")));
        assertTrue(opened.isEmpty());
    }

    @Test
    void neverHandsNonVideoExtensionsToTheDesktop() throws IOException {
        Path folder = directory.toRealPath();
        for (String name : List.of("raccourci.desktop", "script.cmd", "programme.exe", "raccourci.lnk", "inconnu")) {
            Path file = Files.createFile(folder.resolve(name));
            assertThrows(IOException.class, () -> desktop.openVideo(file));
        }
        assertTrue(opened.isEmpty());
    }

    @Test
    void rejectsSymbolicLinksInTheLeafAndItsAncestors() throws IOException {
        Path root = directory.toRealPath();
        Path target = Files.createDirectory(root.resolve("dossier réel"));
        Path video = Files.createFile(target.resolve("vidéo.mkv"));
        Path linkedVideo = root.resolve("raccourci.mkv");
        Path linkedDirectory = root.resolve("dossier lié");
        createSymbolicLink(linkedVideo, video);
        createSymbolicLink(linkedDirectory, target);

        assertThrows(IOException.class, () -> desktop.openVideo(linkedVideo));
        assertThrows(IOException.class, () -> desktop.openVideo(linkedDirectory.resolve(video.getFileName())));
        assertThrows(IOException.class, () -> desktop.openFolder(linkedDirectory));
        assertTrue(opened.isEmpty());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void rejectsDirectoryJunctionsInTheLeafAndItsAncestors() throws Exception {
        Path root = directory.toRealPath();
        Path target = Files.createDirectory(root.resolve("target"));
        Path video = Files.createFile(target.resolve("video.mkv"));
        Path junction = root.resolve("junction");
        var command = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", junction.toString(), target.toString())
                .redirectErrorStream(true).start();
        try {
            assertTrue(command.waitFor(10, TimeUnit.SECONDS));
            assumeTrue(command.exitValue() == 0, "Directory junctions are unavailable on this volume");
            assertThrows(IOException.class, () -> desktop.openFolder(junction));
            assertThrows(IOException.class, () -> desktop.openVideo(junction.resolve(video.getFileName())));
            assertTrue(opened.isEmpty());
        } finally {
            if (command.isAlive()) {
                command.destroyForcibly();
            }
            Files.deleteIfExists(junction);
        }
    }

    @Test
    void reportsAnUnavailableDesktopWithoutCallingAnotherHandler() throws IOException {
        Path output = Files.createFile(directory.toRealPath().resolve("vidéo.mkv"));
        var unavailable = new UnsupportedOperationException("No application can open this file");
        var desktop = new LocalDesktopFiles(file -> {
            throw unavailable;
        });

        assertSame(unavailable, assertThrows(IOException.class, () -> desktop.openVideo(output)).getCause());
    }

    private static void createSymbolicLink(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException | SecurityException unavailable) {
            assumeTrue(false, "Symbolic links are unavailable on this volume");
        }
    }
}
