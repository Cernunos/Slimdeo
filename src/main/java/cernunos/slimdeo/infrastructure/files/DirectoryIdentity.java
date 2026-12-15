// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;

/** Identity of an owned staging directory, independent of temporary size and publication operations. */
record DirectoryIdentity(Object fileKey, FileTime creationTime) {
    static DirectoryIdentity read(Path directory) throws IOException {
        return from(Files.readAttributes(directory, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS));
    }

    static DirectoryIdentity from(BasicFileAttributes attributes) throws IOException {
        if (!attributes.isDirectory()) {
            throw new IOException("The conversion staging directory was replaced");
        }
        // Some providers substitute a modification time when a creation time is unavailable.
        Object fileKey = attributes.fileKey();
        return new DirectoryIdentity(fileKey, fileKey == null ? attributes.creationTime() : null);
    }

    void requireMatch(Path directory) throws IOException {
        if (!equals(read(directory))) {
            throw new IOException("The conversion staging directory was replaced");
        }
    }
}
