// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.ClosedByInterruptException;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Objects;
import java.util.Properties;
import cernunos.slimdeo.application.files.OriginalArchiveFiles;

/** Publishes a verified archive and receipt before claiming and removing the source. */
public final class LocalOriginalArchiveFiles implements OriginalArchiveFiles {
    private static final int BUFFER_BYTES = 128 * 1024;
    private static final String RECEIPT_NAME = "original.properties";
    private static final System.Logger LOG = System.getLogger(LocalOriginalArchiveFiles.class.getName());

    @Override
    public Path createArchive(Path parent) throws IOException {
        var directory = Directory.read(parent);
        var archive = directory.createChild("Slimdeo-originaux-");
        directory.force();
        return archive.path();
    }

    @Override
    public Path move(Path archive, Path source, String sourceSha256, Verification verifyOutput)
            throws IOException, InterruptedException {
        Objects.requireNonNull(verifyOutput);
        if (sourceSha256 == null || !sourceSha256.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("An archive requires the original SHA-256 proof");
        }
        var original = WorkspaceSource.inspect(source, false);
        var parent = Directory.read(original.realPath().getParent());
        var root = Directory.read(archive);
        var entry = root.createChild("fichier-");
        var media = Directory.read(Files.createDirectory(entry.path().resolve("media")));
        var receipt = entry.path().resolve(RECEIPT_NAME);
        WorkspaceSource copy = null;
        Directory holding = null;
        boolean keepReceipt = false;
        try {
            copy = verifiedCopy(original, media, sourceSha256);
            holding = parent.createChild(".slimdeo-original-");
            var staged = holding.path().resolve(original.realPath().getFileName());
            writeReceipt(receipt, original.realPath(), copy.realPath(), staged, sourceSha256);
            media.force();
            entry.force();
            root.force();
            parent.force();
            verifyOutput.verify();
            parent.check();
            holding.check();
            copy.checkIdentity();
            original.checkIdentity();
            if (!Files.notExists(staged, LinkOption.NOFOLLOW_LINKS)) {
                throw new FileAlreadyExistsException(staged.toString());
            }
            // Once publication can detach the source, retain its recovery coordinates.
            keepReceipt = true;
            Files.move(original.realPath(), staged, StandardCopyOption.ATOMIC_MOVE);
            finishMove(original, copy, parent, holding, staged, receipt, sourceSha256, verifyOutput);
            return copy.realPath();
        } finally {
            if (holding != null) {
                deleteEmptyDirectory(holding);
            }
            if (!keepReceipt) {
                if (copy == null) {
                    deleteEmptyDirectory(media);
                    deleteEmptyDirectory(entry);
                } else {
                    discardUnusedCopy(entry, media, copy, receipt);
                }
            }
        }
    }

    private static WorkspaceSource verifiedCopy(WorkspaceSource original, Directory media, String sha256)
            throws IOException, InterruptedException {
        var partial = PartialCopy.create(media);
        Path destination = media.path().resolve(original.realPath().getFileName());
        try {
            copyBytes(original, partial.path());
            var checked = WorkspaceSource.inspect(partial.path(), false);
            readMatching(partial.path(), sha256);
            checked.checkIdentity();
            original.checkIdentity();
            media.check();
            Files.move(partial.path(), destination);
            var published = WorkspaceSource.inspect(destination, false);
            if (!published.identity().equals(checked.identity())) {
                throw new IOException("The verified archive copy changed at publication");
            }
            return published;
        } finally {
            partial.discard(media);
        }
    }

    private static void copyBytes(WorkspaceSource original, Path temporary) throws IOException, InterruptedException {
        try (var input = FileChannel.open(original.realPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
             var output = FileChannel.open(temporary, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            var buffer = ByteBuffer.allocate(BUFFER_BYTES);
            while (input.read(buffer) != -1) {
                checkInterrupted();
                buffer.flip();
                while (buffer.hasRemaining()) {
                    output.write(buffer);
                }
                buffer.clear();
            }
            Files.getFileAttributeView(temporary, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS)
                    .setTimes(original.identity().lastModifiedTime(), null, null);
            output.force(true);
        } catch (ClosedByInterruptException interrupted) {
            Thread.interrupted();
            throw new InterruptedException("Archive copy interrupted");
        }
    }

    private static WorkspaceSource readMatching(Path path, String sha256) throws IOException, InterruptedException {
        var file = WorkspaceSource.inspect(path, true);
        if (file.sha256().filter(sha256::equals).isEmpty()) {
            throw new IOException("The file does not match the recorded original SHA-256");
        }
        return file;
    }

    private static void writeReceipt(Path receipt, Path source, Path archived, Path staged, String sha256)
            throws IOException {
        var properties = new Properties();
        properties.setProperty("format", "slimdeo-original-archive-v1");
        properties.setProperty("source", source.toString());
        properties.setProperty("archive", archived.toString());
        properties.setProperty("holding", staged.toString());
        properties.setProperty("sha256", sha256);
        try (var output = FileChannel.open(receipt, StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW,
                LinkOption.NOFOLLOW_LINKS)) {
            properties.store(Channels.newOutputStream(output), "Slimdeo original archive");
            output.force(true);
        }
    }

    private static void finishMove(WorkspaceSource original, WorkspaceSource copy, Directory parent, Directory holding,
                                   Path staged, Path receipt, String sha256, Verification verifyOutput)
            throws IOException, InterruptedException {
        try {
            var claimed = WorkspaceSource.inspect(staged, false);
            if (!claimed.identity().equals(original.identity())) {
                throw new IOException("The claimed source identity differs from the original");
            }
            readMatching(staged, sha256);
            readMatching(copy.realPath(), sha256);
            verifyOutput.verify();
            copy.checkIdentity();
            holding.check();
            claimed.checkIdentity();
            Files.delete(staged);
        } catch (IOException | InterruptedException | RuntimeException failure) {
            // Restoration must finish even when the requested cancellation interrupted verification.
            boolean interrupted = Thread.interrupted();
            try {
                restore(original.realPath(), parent, holding, staged);
            } catch (IOException | InterruptedException | RuntimeException recoveryFailure) {
                failure.addSuppressed(recoveryFailure);
                if (interrupted || failure instanceof InterruptedException || recoveryFailure instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                throw new RecoveryRequired(receipt, failure);
            }
            if (interrupted && !(failure instanceof InterruptedException)) {
                Thread.currentThread().interrupt();
            }
            throw failure;
        }
    }

    private static void restore(Path source, Directory parent, Directory holding, Path staged)
            throws IOException, InterruptedException {
        holding.check();
        parent.check();
        var held = WorkspaceSource.inspect(staged, false);
        // A hard link restores the original name without replacing a new file at that name.
        Files.createLink(source, staged);
        var restored = WorkspaceSource.inspect(source, false);
        if (!held.identity().equals(restored.identity()) || !Files.isSameFile(source, staged)) {
            throw new IOException("The restored name does not identify the held source");
        }
        parent.check();
        holding.check();
        held.checkIdentity();
        restored.checkIdentity();
        Files.delete(staged);
    }

    private static void discardUnusedCopy(Directory entry, Directory media, WorkspaceSource copy, Path receipt) {
        try {
            entry.check();
            media.check();
            copy.checkIdentity();
            Files.delete(copy.realPath());
            Files.delete(media.path());
            Files.deleteIfExists(receipt);
            Files.delete(entry.path());
        } catch (IOException | InterruptedException | RuntimeException failure) {
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOG.log(System.Logger.Level.DEBUG, "Could not remove the unused archive copy", failure);
        }
    }

    private static void deleteEmptyDirectory(Directory directory) {
        try {
            directory.check();
            Files.delete(directory.path());
        } catch (IOException | RuntimeException failure) {
            // A nonempty holding folder remains reachable via the receipt.
            LOG.log(System.Logger.Level.DEBUG, "Could not remove a temporary archive directory", failure);
        }
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Archive copy interrupted");
        }
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private record PartialCopy(Path path, Object key, FileTime createdAt) {
        private static PartialCopy create(Directory media) throws IOException {
            media.check();
            Path path = Files.createTempFile(media.path(), ".slimdeo-", ".part");
            var info = attributes(path);
            return new PartialCopy(path, fileKey(path, info), info.creationTime());
        }

        private void discard(Directory media) {
            try {
                media.check();
                var existing = attributes(path);
                if (existing.isRegularFile() && Objects.equals(key, fileKey(path, existing))
                        && createdAt.equals(existing.creationTime())) {
                    Files.delete(path);
                }
            } catch (NoSuchFileException published) {
                // Publishing already moved the temporary file.
            } catch (IOException | RuntimeException failure) {
                LOG.log(System.Logger.Level.DEBUG, "Could not remove the partial archive copy", failure);
            }
        }

        private static Object fileKey(Path path, BasicFileAttributes info) {
            var nativeId = WindowsFileIdentity.read(path);
            return nativeId == null ? info.fileKey() : nativeId;
        }
    }

    private record Directory(Path path, Object key, FileTime createdAt) {
        static Directory read(Path requested) throws IOException {
            Path path = requested.toAbsolutePath().normalize();
            var attributes = attributes(path);
            Path real = path.toRealPath();
            if (!attributes.isDirectory() || !LocalPaths.resolvesDirectly(path, real)) {
                throw new IOException("The archive or source directory is redirected");
            }
            Object key = attributes.fileKey();
            return new Directory(real, key, key == null ? attributes.creationTime() : null);
        }

        Directory createChild(String prefix) throws IOException {
            check();
            var child = read(Files.createTempDirectory(path, prefix));
            check();
            return child;
        }

        void check() throws IOException {
            if (!equals(read(path))) {
                throw new IOException("The archive or source directory changed");
            }
        }

        void force() throws IOException {
            check();
            if (Files.getFileStore(path).supportsFileAttributeView("posix")) {
                try (var directory = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                    directory.force(true);
                }
            }
        }
    }
}
