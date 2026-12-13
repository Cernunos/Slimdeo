// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.conversion.ConversionWorkspace;
import cernunos.slimdeo.domain.batch.FileIdentity;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileStore;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Optional;
import java.util.OptionalLong;

public final class LocalConversionWorkspace implements ConversionWorkspace {
    private final Optional<WorkspaceRecovery> recovery;

    public LocalConversionWorkspace() {
        recovery = Optional.empty();
    }

    public LocalConversionWorkspace(Optional<Path> stateDirectory) {
        recovery = Optional.of(new WorkspaceRecovery(stateDirectory.orElseGet(LocalStateFiles::defaultDirectory)));
    }

    @Override
    public void recover() throws InterruptedException {
        if (recovery.isPresent()) {
            recovery.orElseThrow().recover();
        }
    }

    @Override
    public Staging open(Path source, Path destination) throws IOException, InterruptedException {
        checkInterrupted();
        Path finalPath = resolveDestination(destination);
        requireAbsent(finalPath);
        Path parent = finalPath.getParent();
        FileStore volume = checkDestinationSpace(parent);
        Path directory = createStagingDirectory(parent, volume);
        DirectoryIdentity identity = readStagingIdentity(directory);
        WorkspaceRecovery.Registration registration = null;
        try {
            probePublication(directory, identity, volume);
            if (recovery.isPresent()) {
                try {
                    registration = recovery.orElseThrow().register(directory);
                } catch (IOException | SecurityException unavailable) {
                    // This run can still clean its own workspace when it returns normally.
                    checkInterrupted();
                    identity.requireMatch(directory);
                }
            }
            SourceFile sourceFile = SourceFile.inspect(source);
            requireAbsent(finalPath);
            checkInterrupted();
            return new LocalStaging(sourceFile, finalPath, directory, identity, registration);
        } catch (IOException | InterruptedException | RuntimeException failure) {
            try {
                if (registration == null) {
                    deleteOwnedDirectory(directory, identity);
                } else {
                    registration.close();
                }
            } catch (IOException | SecurityException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    @Override
    public SourceStaging openAnalysis(Path source) throws IOException, InterruptedException {
        checkInterrupted();
        SourceFile sourceFile = SourceFile.inspect(source);
        // The JVM creates a private directory on the system temporary volume.
        Path directory = Files.createTempDirectory("slimdeo-analysis-");
        return new LocalSourceStaging(sourceFile, directory, DirectoryIdentity.read(directory));
    }

    private static Path resolveDestination(Path destination) throws IOException {
        Path requestedDestination = destination.toAbsolutePath().normalize();
        if (requestedDestination.getParent() == null) {
            throw new ConversionPreflightException(Reason.DESTINATION_UNAVAILABLE);
        }
        Path parent;
        try {
            parent = requireUnredirectedParent(requestedDestination);
            if (!attributes(parent).isDirectory()) {
                throw new ConversionPreflightException(Reason.DESTINATION_UNAVAILABLE);
            }
        } catch (ConversionPreflightException failure) {
            throw failure;
        } catch (IOException | SecurityException inaccessible) {
            throw new ConversionPreflightException(Reason.DESTINATION_UNAVAILABLE, inaccessible);
        }
        return parent.resolve(requestedDestination.getFileName());
    }

    private static Path requireUnredirectedParent(Path destination) throws IOException {
        Path parent = destination.getParent();
        Path realParent = parent.toRealPath();
        if (!LocalPaths.resolvesDirectly(parent, realParent)) {
            throw new ConversionPreflightException(Reason.DESTINATION_UNAVAILABLE);
        }
        return realParent;
    }

    private static void requireAbsent(Path destination) throws IOException {
        try {
            attributes(destination);
        } catch (NoSuchFileException absent) {
            return;
        } catch (IOException | SecurityException inaccessible) {
            throw new ConversionPreflightException(Reason.DESTINATION_UNAVAILABLE, inaccessible);
        }
        throw new FileAlreadyExistsException(destination.toString());
    }

    private static FileStore checkDestinationSpace(Path parent) throws IOException {
        try {
            FileStore volume = Files.getFileStore(parent);
            requireUsableSpace(volume.getUsableSpace());
            return volume;
        } catch (ConversionPreflightException failure) {
            throw failure;
        } catch (IOException | SecurityException inaccessible) {
            throw new ConversionPreflightException(Reason.DESTINATION_UNAVAILABLE, inaccessible);
        }
    }

    static void requireUsableSpace(long usableBytes) throws ConversionPreflightException {
        // A positive snapshot gives no guarantee about the space a conversion will consume.
        if (usableBytes == 0) {
            throw new ConversionPreflightException(Reason.INSUFFICIENT_SPACE);
        }
    }

    private static Path createStagingDirectory(Path parent, FileStore volume) throws IOException {
        try {
            if (volume.supportsFileAttributeView("posix")) {
                return Files.createTempDirectory(parent, ".slimdeo-",
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            }
            return Files.createTempDirectory(parent, ".slimdeo-");
        } catch (IOException | SecurityException failure) {
            throw destinationFailure(volume, Reason.DESTINATION_UNAVAILABLE, failure);
        }
    }

    private static DirectoryIdentity readStagingIdentity(Path directory) throws IOException {
        try {
            return DirectoryIdentity.read(directory);
        } catch (IOException | SecurityException failure) {
            // Ownership cannot be established if the new directory has already disappeared or been replaced.
            throw new ConversionPreflightException(Reason.DESTINATION_UNAVAILABLE, failure);
        }
    }

    private static void probePublication(Path directory, DirectoryIdentity identity, FileStore volume)
            throws IOException, InterruptedException {
        Path file = directory.resolve("publication-probe");
        Path link = directory.resolve("publication-probe-link");
        checkInterrupted();
        try {
            identity.requireMatch(directory);
            Files.write(file, new byte[]{0}, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (ClosedByInterruptException interruptedWrite) {
            Thread.interrupted();
            throw new InterruptedException("Destination inspection interrupted");
        } catch (IOException | SecurityException failure) {
            throw destinationFailure(volume, Reason.DESTINATION_UNAVAILABLE, failure);
        }

        try {
            Files.createLink(link, file);
        } catch (AccessDeniedException | SecurityException denied) {
            throw destinationFailure(volume, Reason.DESTINATION_UNAVAILABLE, denied);
        } catch (IOException | UnsupportedOperationException failure) {
            throw destinationFailure(volume, Reason.PUBLICATION_UNSUPPORTED, failure);
        }
        try {
            identity.requireMatch(directory);
            Files.delete(link);
            Files.delete(file);
        } catch (IOException | SecurityException failure) {
            throw new ConversionPreflightException(Reason.DESTINATION_UNAVAILABLE, failure);
        }
    }

    private static ConversionPreflightException destinationFailure(FileStore volume, Reason reason, Throwable failure) {
        try {
            if (volume.getUsableSpace() == 0) {
                return new ConversionPreflightException(Reason.INSUFFICIENT_SPACE, failure);
            }
        } catch (IOException | SecurityException unavailable) {
            failure.addSuppressed(unavailable);
        }
        return new ConversionPreflightException(reason, failure);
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

    static String sha256OfRegularFile(Path file) throws IOException, InterruptedException {
        return fingerprint(file).sha256();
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
            return from(attributes(directory));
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

    private static void deleteOwnedDirectory(Path directory, DirectoryIdentity identity) throws IOException {
        try {
            identity.requireMatch(directory);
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

    private record SourceFingerprint(FileIdentity identity, String sha256) {
    }

    private record SourceFile(Path requestedPath, Path realPath, SourceFingerprint fingerprint) {
        static SourceFile inspect(Path path) throws IOException, InterruptedException {
            Path requested = path.toAbsolutePath().normalize();
            Path real = requested.toRealPath();
            if (!LocalPaths.resolvesDirectly(requested, real)) {
                throw new ConversionPreflightException(Reason.SOURCE_CHANGED);
            }
            return new SourceFile(requested, real, LocalConversionWorkspace.fingerprint(real));
        }

        void checkIdentity() throws IOException, InterruptedException {
            checkInterrupted();
            try {
                if (requestedPath.toRealPath().equals(realPath) && FileIdentity.read(realPath).equals(fingerprint.identity())) {
                    return;
                }
            } catch (IOException unavailable) {
                throw new ConversionPreflightException(Reason.SOURCE_CHANGED, unavailable);
            }
            throw new ConversionPreflightException(Reason.SOURCE_CHANGED);
        }
    }

    private static class LocalSourceStaging implements SourceStaging {
        final SourceFile source;
        final Path directory;
        final DirectoryIdentity directoryIdentity;

        private LocalSourceStaging(SourceFile source, Path directory, DirectoryIdentity directoryIdentity) {
            this.source = source;
            this.directory = directory;
            this.directoryIdentity = directoryIdentity;
        }

        @Override
        public Path directory() {
            return directory;
        }

        @Override
        public Optional<String> sourceSha256() {
            return Optional.of(source.fingerprint().sha256());
        }

        @Override
        public void checkSourceIdentity() throws IOException, InterruptedException {
            source.checkIdentity();
        }

        @Override
        public void checkSource() throws IOException, InterruptedException {
            checkSourceIdentity();
            if (!fingerprint(source.realPath()).equals(source.fingerprint())) {
                throw new ConversionPreflightException(Reason.SOURCE_CHANGED);
            }
        }

        @Override
        public OptionalLong temporaryBytes() {
            try {
                directoryIdentity.requireMatch(directory);
                var snapshot = new TemporaryBytes(directory, directoryIdentity);
                Files.walkFileTree(directory, snapshot);
                directoryIdentity.requireMatch(directory);
                return OptionalLong.of(snapshot.bytes);
            } catch (IOException | SecurityException | ArithmeticException inconsistentSample) {
                return OptionalLong.empty();
            }
        }

        @Override
        public void close() throws IOException {
            deleteOwnedDirectory(directory, directoryIdentity);
        }
    }

    private static final class TemporaryBytes extends SimpleFileVisitor<Path> {
        private final Path root;
        private final DirectoryIdentity rootIdentity;
        private final Deque<DirectoryIdentity> visited = new ArrayDeque<>();
        private long bytes;

        private TemporaryBytes(Path root, DirectoryIdentity rootIdentity) {
            this.root = root;
            this.rootIdentity = rootIdentity;
        }

        @Override
        public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
            DirectoryIdentity expected = directory.equals(root) ? rootIdentity : DirectoryIdentity.from(attributes);
            expected.requireMatch(directory);
            visited.push(expected);
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
            if (attributes.isRegularFile()) {
                bytes = Math.addExact(bytes, attributes.size());
            }
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
            if (failure != null) {
                throw failure;
            }
            visited.pop().requireMatch(directory);
            return FileVisitResult.CONTINUE;
        }
    }

    private static final class LocalStaging extends LocalSourceStaging implements Staging {
        private final Path destination;
        private final WorkspaceRecovery.Registration registration;

        private LocalStaging(SourceFile source, Path destination, Path directory, DirectoryIdentity directoryIdentity,
                             WorkspaceRecovery.Registration registration) {
            super(source, directory, directoryIdentity);
            this.destination = destination;
            this.registration = registration;
        }

        @Override
        public void publish(Path candidate) throws IOException {
            Path file = requireOwnedCandidate(candidate);
            FileIdentity before = FileIdentity.read(file);
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("Conversion interrupted before publication");
            }
            try (var channel = FileChannel.open(file, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                channel.force(true);
            }
            if (!before.equals(FileIdentity.read(requireOwnedCandidate(candidate)))) {
                throw new IOException("The candidate changed before publication");
            }
            requireUnredirectedParent(destination);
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
            if (registration == null) {
                super.close();
            } else {
                registration.close();
            }
        }

        private Path requireOwnedCandidate(Path candidate) throws IOException {
            directoryIdentity.requireMatch(directory);
            Path file = candidate.toAbsolutePath();
            if (!directory.equals(file.getParent()) || !attributes(file).isRegularFile()
                    || Files.isSameFile(file, source.realPath())) {
                throw new IOException("The candidate must be a separate regular file in this conversion's staging directory");
            }
            return file;
        }
    }
}
