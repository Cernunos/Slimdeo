// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import io.github.cernunos.slimdeo.infrastructure.files.WorkspaceRecovery.Claim;
import io.github.cernunos.slimdeo.infrastructure.files.WorkspaceRecovery.DirectoryStamp;

/** Deletes an already authenticated workspace without following directory redirections. */
final class OwnedWorkspaceTree {
    private OwnedWorkspaceTree() {
    }

    static boolean remove(Claim claim, boolean recovering) throws IOException {
        try (var parent = Files.newDirectoryStream(claim.directory().getParent())) {
            if (parent instanceof SecureDirectoryStream<Path> secureParent) {
                removeThroughHandles(claim, secureParent);
                return true;
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
        // Providers without directory handles can revalidate a flat workspace without descending
        // into a stale child directory. Leave deeper trees from an interrupted run in place.
        if (recovering && !isFlat(claim.directory())) {
            return false;
        }
        emptyDirectTree(claim, claim.directory(), claim.directoryStamp(), !recovering);
        claim.requireOwned();
        Files.delete(claim.marker());
        claim.requireDirectories();
        Files.delete(claim.directory());
        return true;
    }

    private static void removeThroughHandles(Claim claim, SecureDirectoryStream<Path> parent) throws IOException {
        Path name = claim.directory().getFileName();
        Path markerName = claim.marker().getFileName();
        claim.parentStamp().require(handleIdentity(parent));
        try (var stage = parent.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
            claim.directoryStamp().require(handleIdentity(stage));
            var marker = item(stage, markerName);
            var anchor = item(parent, claim.anchor().getFileName());
            if (!marker.isRegularFile() || !anchor.isRegularFile() || marker.fileKey() == null
                    || !marker.fileKey().equals(anchor.fileKey())) {
                throw new IOException("The pinned workspace marker no longer matches its anchor");
            }
            claim.requireOwned();
            emptyHandles(stage, markerName);
            stage.deleteFile(markerName);
        }
        claim.directoryStamp().require(DirectoryStamp.from(item(parent, name)));
        parent.deleteDirectory(name);
    }

    private static DirectoryStamp handleIdentity(SecureDirectoryStream<Path> openDirectory) throws IOException {
        var attributes = openDirectory.getFileAttributeView(BasicFileAttributeView.class).readAttributes();
        return DirectoryStamp.from(attributes);
    }

    private static BasicFileAttributes item(SecureDirectoryStream<Path> openDirectory, Path name) throws IOException {
        return openDirectory.getFileAttributeView(name, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS)
                .readAttributes();
    }

    private static void emptyHandles(SecureDirectoryStream<Path> directory, Path except) throws IOException {
        for (Path path : directory) {
            Path name = path.getFileName();
            if (name.equals(except)) {
                continue;
            }
            var attributes = item(directory, name);
            if (attributes.isDirectory()) {
                var identity = DirectoryStamp.from(attributes);
                try (var child = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                    identity.require(handleIdentity(child));
                    emptyHandles(child, null);
                }
                identity.require(DirectoryStamp.from(item(directory, name)));
                directory.deleteDirectory(name);
            } else {
                requirePrivateEntry(attributes);
                directory.deleteFile(name);
            }
        }
    }

    private static boolean isFlat(Path directory) throws IOException {
        try (var children = Files.newDirectoryStream(directory)) {
            for (Path child : children) {
                var attributes = WorkspaceRecovery.attributes(child);
                if (!attributes.isRegularFile() && !attributes.isSymbolicLink()) {
                    return false;
                }
            }
            return true;
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }

    private static void emptyDirectTree(Claim claim, Path path, DirectoryStamp stamp, boolean allowSubdirectories)
            throws IOException {
        claim.requireOwned();
        stamp.require(path);
        try (var children = Files.newDirectoryStream(path)) {
            for (Path child : children) {
                if (child.equals(claim.marker())) {
                    continue;
                }
                claim.requireOwned();
                stamp.require(path);
                var attributes = WorkspaceRecovery.attributes(child);
                if (allowSubdirectories && attributes.isDirectory()) {
                    var childStamp = DirectoryStamp.read(child);
                    emptyDirectTree(claim, child, childStamp, true);
                    childStamp.require(child);
                } else {
                    requirePrivateEntry(attributes);
                }
                claim.requireOwned();
                stamp.require(path);
                Files.delete(child);
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }

    private static void requirePrivateEntry(BasicFileAttributes attributes) throws IOException {
        if (!attributes.isRegularFile() && !attributes.isSymbolicLink()) {
            throw new IOException("Unexpected entry in the conversion workspace");
        }
    }
}
