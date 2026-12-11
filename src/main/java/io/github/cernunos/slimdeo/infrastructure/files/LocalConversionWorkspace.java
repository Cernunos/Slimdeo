// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import io.github.cernunos.slimdeo.application.ConversionWorkspace;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class LocalConversionWorkspace implements ConversionWorkspace {
    @Override
    public Staging open(Path source, Path destination) throws IOException, InterruptedException {
        Path requestedDestination = destination.toAbsolutePath();
        if (requestedDestination.getParent() == null) {
            throw new IOException("The destination must be a file");
        }
        Path parent = requestedDestination.getParent().toRealPath();
        Path finalPath = parent.resolve(requestedDestination.getFileName());
        requireAbsent(finalPath);

        Path requestedSource = source.toAbsolutePath();
        Path sourceFile = requestedSource.toRealPath();
        SourceFingerprint fingerprint = fingerprint(sourceFile);
        checkInterrupted();

        Path directory = createStagingDirectory(parent);
        try {
            return new LocalStaging(requestedSource, sourceFile, fingerprint, finalPath, directory,
                    DirectoryIdentity.read(directory));
        } catch (IOException failure) {
            try {
                Files.delete(directory);
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    private static void requireAbsent(Path destination) throws IOException {
        try {
            attributes(destination);
        } catch (NoSuchFileException absent) {
            return;
        }
        throw new FileAlreadyExistsException(destination.toString());
    }

    private static Path createStagingDirectory(Path parent) throws IOException {
        if (Files.getFileStore(parent).supportsFileAttributeView("posix")) {
            return Files.createTempDirectory(parent, ".slimdeo-",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        }
        return Files.createTempDirectory(parent, ".slimdeo-");
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Conversion interrupted");
        }
    }

    private static SourceFingerprint fingerprint(Path source) throws IOException, InterruptedException {
        checkInterrupted();
        FileIdentity before = FileIdentity.read(source);
        MessageDigest digest = sha256();
        try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer = new byte[128 * 1024];
            int bytesRead;
            while ((bytesRead = input.read(buffer)) != -1) {
                checkInterrupted();
                digest.update(buffer, 0, bytesRead);
            }
        } catch (ClosedByInterruptException interruptedRead) {
            Thread.interrupted();
            throw new InterruptedException("Source inspection interrupted");
        }
        checkInterrupted();
        if (!before.equals(FileIdentity.read(source))) {
            throw new IOException("The source changed while it was being read");
        }
        return new SourceFingerprint(before, HexFormat.of().formatHex(digest.digest()));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", impossible);
        }
    }

    private record FileIdentity(Object fileKey, FileTime creationTime, FileTime lastModifiedTime, long size) {
        static FileIdentity read(Path file) throws IOException {
            var attributes = attributes(file);
            if (!attributes.isRegularFile()) {
                throw new IOException("The source must be a regular file");
            }
            return new FileIdentity(attributes.fileKey(), attributes.creationTime(), attributes.lastModifiedTime(),
                    attributes.size());
        }
    }

    private record DirectoryIdentity(Object fileKey, FileTime creationTime) {
        static DirectoryIdentity read(Path directory) throws IOException {
            var attributes = attributes(directory);
            if (!attributes.isDirectory()) {
                throw new IOException("The conversion staging directory was replaced");
            }
            // Some providers substitute a modification time when a creation time is unavailable.
            Object fileKey = attributes.fileKey();
            return new DirectoryIdentity(fileKey, fileKey == null ? attributes.creationTime() : null);
        }
    }

    private record SourceFingerprint(FileIdentity identity, String sha256) {
    }

    private record LocalStaging(Path requestedSource, Path sourceFile, SourceFingerprint sourceFingerprint,
                                Path destination, Path directory, DirectoryIdentity directoryIdentity)
            implements Staging {
        @Override
        public void checkSource() throws IOException, InterruptedException {
            if (!requestedSource.toRealPath().equals(sourceFile) || !fingerprint(sourceFile).equals(sourceFingerprint)) {
                throw new IOException("The source changed during conversion");
            }
        }

        @Override
        public void publish(Path candidate) throws IOException {
            Path file = requireOwnedCandidate(candidate);
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("Conversion interrupted before publication");
            }
            // A hard link adds a new name for the complete file. It cannot replace an occupied name.
            try {
                Files.createLink(destination, file);
            } catch (UnsupportedOperationException unsupported) {
                throw new IOException("The destination file system does not support safe publication by hard link", unsupported);
            }
        }

        @Override
        public void discard(Path candidate) throws IOException {
            Files.delete(requireOwnedCandidate(candidate));
        }

        @Override
        public void close() throws IOException {
            try {
                requireOwnedDirectory();
            } catch (NoSuchFileException alreadyRemoved) {
                return;
            }
            Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes ignored) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path subdirectory, IOException failure) throws IOException {
                    if (failure != null) {
                        throw failure;
                    }
                    Files.delete(subdirectory);
                    return FileVisitResult.CONTINUE;
                }
            });
        }

        private void requireOwnedDirectory() throws IOException {
            if (!directoryIdentity.equals(DirectoryIdentity.read(directory))) {
                throw new IOException("The conversion staging directory was replaced");
            }
        }

        private Path requireOwnedCandidate(Path candidate) throws IOException {
            requireOwnedDirectory();
            Path file = candidate.toAbsolutePath();
            if (!directory.equals(file.getParent()) || !attributes(file).isRegularFile()
                    || Files.isSameFile(file, sourceFile)) {
                throw new IOException("The candidate must be a separate regular file in this conversion's staging directory");
            }
            return file;
        }
    }
}
