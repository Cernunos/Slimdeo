// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.awt.AWTError;
import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import io.github.cernunos.slimdeo.application.BatchFiles;
import io.github.cernunos.slimdeo.application.DesktopFiles;

/** Hands direct, existing paths to the system file association. */
public final class LocalDesktopFiles implements DesktopFiles {
    @FunctionalInterface
    interface OpenOperation {
        void open(File file) throws IOException;
    }

    private final OpenOperation operation;

    public LocalDesktopFiles() {
        this(LocalDesktopFiles::openOnDesktop);
    }

    LocalDesktopFiles(OpenOperation operation) {
        this.operation = operation;
    }

    @Override
    public void openVideo(Path verifiedOutput) throws IOException {
        open(verifiedOutput, false);
    }

    @Override
    public void openFolder(Path approvedFolder) throws IOException {
        open(approvedFolder, true);
    }

    private void open(Path path, boolean folder) throws IOException {
        if (!path.isAbsolute() || !path.equals(path.normalize())) {
            throw new IOException("Opening a file or folder requires a direct absolute path");
        }
        try {
            var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (folder ? !attributes.isDirectory() : !attributes.isRegularFile()) {
                throw new IOException("The file or folder is no longer available at the approved path");
            }
            Path realPath = path.toRealPath();
            if (!LocalPaths.resolvesDirectly(path, realPath) || !Files.isReadable(realPath)) {
                throw new IOException("The file or folder is redirected or inaccessible");
            }
            if (!folder && !BatchFiles.hasVideoExtension(realPath)) {
                throw new IOException("This file extension is not supported for opening a video");
            }
            operation.open(realPath.toFile());
        } catch (IllegalArgumentException | UnsupportedOperationException | SecurityException | AWTError failure) {
            throw new IOException("The desktop could not open this file or folder", failure);
        }
    }

    private static void openOnDesktop(File file) throws IOException {
        if (!Desktop.isDesktopSupported()) {
            throw new IOException("Opening files and folders is unavailable in this desktop session");
        }
        Desktop desktop = Desktop.getDesktop();
        if (!desktop.isSupported(Desktop.Action.OPEN)) {
            throw new IOException("The desktop does not support opening a file or folder");
        }
        desktop.open(file);
    }
}
