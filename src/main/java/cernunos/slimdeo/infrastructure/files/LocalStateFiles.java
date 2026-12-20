// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InputStreamReader;
import java.io.Serial;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Predicate;
import cernunos.slimdeo.application.batch.BatchStoreException;
import cernunos.slimdeo.application.batch.BatchStoreException.Reason;

/** Resolves Slimdeo's state directory and confines state I/O to it under an exclusive lock. */
final class LocalStateFiles implements AutoCloseable {
    private static final String TEMPORARY = ".state-write.tmp";
    private static final String DIAGNOSTIC_TEMPORARY = ".diagnostic-write.tmp";
    private static final ConcurrentMap<Path, Object> JVM_LOCKS = new ConcurrentHashMap<>();

    private final Path directory;
    private final Object directoryKey;
    private final FileTime directoryCreatedAt;
    private final FileChannel lockChannel;
    private final FileLock lock;
    private final Object lockOwner;
    private final Path lockPath;
    private final String temporaryName;

    private LocalStateFiles(Path directory, BasicFileAttributes attributes, FileChannel lockChannel, FileLock lock,
                            Object lockOwner, Path lockPath, String temporaryName) {
        this.directory = directory;
        directoryKey = attributes.fileKey();
        directoryCreatedAt = attributes.creationTime();
        this.lockChannel = lockChannel;
        this.lock = lock;
        this.lockOwner = lockOwner;
        this.lockPath = lockPath;
        this.temporaryName = temporaryName;
    }

    static Path defaultDirectory() {
        Path home = Path.of(System.getProperty("user.home"));
        if (File.separatorChar == '\\') {
            Path local = directoryFromEnvironment("LOCALAPPDATA").orElse(home.resolve("AppData").resolve("Local"));
            return local.resolve("Slimdeo");
        }
        Path state = directoryFromEnvironment("XDG_STATE_HOME").orElse(home.resolve(".local").resolve("state"));
        return state.resolve("slimdeo");
    }

    private static Optional<Path> directoryFromEnvironment(String name) {
        try {
            return Optional.ofNullable(System.getenv(name)).map(Path::of).filter(Path::isAbsolute);
        } catch (InvalidPathException invalid) {
            return Optional.empty();
        }
    }

    static LocalStateFiles open(Path path) throws IOException {
        return open(path, "state.lock", TEMPORARY);
    }

    static LocalStateFiles openDiagnostics(Path path) throws IOException {
        return open(path, "diagnostic.lock", DIAGNOSTIC_TEMPORARY);
    }

    private static LocalStateFiles open(Path path, String lockName, String temporaryName) throws IOException {
        Path requested = path.toAbsolutePath().normalize();
        if (requested.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.createDirectories(requested, PosixFilePermissions.asFileAttribute(
                    PosixFilePermissions.fromString("rwx------")));
        } else {
            Files.createDirectories(requested);
        }
        Path directory = requested.toRealPath();
        if (!attributes(requested).isDirectory() || !LocalPaths.resolvesDirectly(requested, directory)) {
            throw new IOException("Slimdeo's state directory is redirected");
        }
        // Opening and closing a second channel can release the first channel's lock on some systems.
        var owner = new Object();
        Path lockPath = directory.resolve(lockName);
        if (JVM_LOCKS.putIfAbsent(lockPath, owner) != null) {
            throw new BatchStoreException(Reason.IN_USE);
        }
        FileChannel channel = null;
        try {
            channel = FileChannel.open(lockPath, StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            FileLock lock = channel.tryLock();
            if (lock == null) {
                throw new BatchStoreException(Reason.IN_USE);
            }
            return new LocalStateFiles(directory, attributes(directory), channel, lock, owner, lockPath, temporaryName);
        } catch (OverlappingFileLockException secondSession) {
            var failure = new BatchStoreException(Reason.IN_USE, secondSession);
            closeAfterFailure(channel, failure);
            JVM_LOCKS.remove(lockPath, owner);
            throw failure;
        } catch (IOException | RuntimeException failure) {
            closeAfterFailure(channel, failure);
            JVM_LOCKS.remove(lockPath, owner);
            throw failure;
        }
    }

    Optional<Properties> read(String name, int maximumBytes) throws IOException {
        var content = readBytes(name, maximumBytes);
        if (content.isEmpty()) {
            return Optional.empty();
        }
        byte[] bytes = content.orElseThrow();
        var properties = new Properties();
        try (var reader = new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8.newDecoder())) {
            properties.load(reader);
            return Optional.of(properties);
        } catch (IllegalArgumentException | CharacterCodingException malformed) {
            throw new MalformedStateFile("Malformed state file: " + name, malformed);
        }
    }

    Optional<byte[]> readBytes(String name, int maximumBytes) throws IOException {
        Path file = local(name);
        byte[] bytes;
        try {
            if (!attributes(file).isRegularFile()) {
                throw new MalformedStateFile("Invalid state file: " + name, null);
            }
            try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                bytes = input.readNBytes(maximumBytes + 1);
            }
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        }
        if (bytes.length > maximumBytes) {
            throw new MalformedStateFile("State file exceeds the supported size: " + name, null);
        }
        return Optional.of(bytes);
    }

    static final class MalformedStateFile extends IOException {
        @Serial
        private static final long serialVersionUID = 1L;

        private MalformedStateFile(String message, Throwable cause) {
            super(message, cause);
        }
    }

    void replace(String name, Properties properties, int maximumBytes) throws IOException {
        var writer = new StringWriter();
        properties.store(writer, null);
        replace(name, writer.toString().getBytes(StandardCharsets.UTF_8), maximumBytes);
    }

    void replace(String name, byte[] bytes, int maximumBytes) throws IOException {
        if (bytes.length > maximumBytes) {
            throw new IOException("State file exceeds the supported size: " + name);
        }

        Path file = local(name);
        requireRegularIfPresent(file);
        Path temporary = local(temporaryName);
        requireRegularIfPresent(temporary);
        Files.deleteIfExists(temporary);
        try {
            try (var output = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                var buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    output.write(buffer);
                }
                output.force(true);
            }
            requireDirectory();
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException failure) {
            try {
                requireDirectory();
                Files.deleteIfExists(temporary);
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    List<String> names(Predicate<String> matches) throws IOException {
        requireDirectory();
        try (var files = Files.list(directory)) {
            return files.map(path -> path.getFileName().toString()).filter(matches).sorted().toList();
        }
    }

    List<String> newestNames(Predicate<String> matches, int limit) throws IOException {
        requireDirectory();
        var recent = new PriorityQueue<String>(limit);
        try (var files = Files.list(directory)) {
            for (var entries = files.iterator(); entries.hasNext();) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedIOException("Local attempt history reading cancelled");
                }
                String name = entries.next().getFileName().toString();
                if (matches.test(name)) {
                    recent.add(name);
                    if (recent.size() > limit) {
                        recent.remove();
                    }
                }
            }
        }
        return recent.stream().sorted().toList();
    }

    void delete(String name) throws IOException {
        Path file = local(name);
        requireRegularIfPresent(file);
        Files.deleteIfExists(file);
    }

    void clearTemporary() throws IOException {
        delete(temporaryName);
    }

    @FunctionalInterface
    interface ExportWriter {
        void write(BufferedWriter output) throws IOException;
    }

    void export(Path destination, ExportWriter content) throws IOException {
        Path target = destination.toAbsolutePath().normalize();
        if (target.getParent() == null) {
            throw new IOException("An export needs a file name");
        }
        Path parent = target.getParent().toRealPath();
        if (parent.startsWith(directory)) {
            throw new IOException("An export must be outside Slimdeo's state directory");
        }
        requireDirectory();
        Path temporary = Files.createTempFile(parent, ".slimdeo-export-", ".tmp");
        try {
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                 var writer = new BufferedWriter(Channels.newWriter(channel, StandardCharsets.UTF_8))) {
                content.write(writer);
                writer.flush();
                channel.force(true);
            }
            if (!parent.equals(parent.toRealPath())) {
                throw new IOException("The export directory was redirected");
            }
            // The complete export gains its final name without a check-then-replace race.
            Files.createLink(parent.resolve(target.getFileName()), temporary);
        } catch (IOException | RuntimeException failure) {
            try {
                if (parent.equals(parent.toRealPath())) {
                    Files.deleteIfExists(temporary);
                }
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
        Files.deleteIfExists(temporary);
    }

    private Path local(String name) throws IOException {
        requireDirectory();
        return directory.resolve(name);
    }

    private void requireDirectory() throws IOException {
        if (!lock.isValid()) {
            throw new IOException("Slimdeo's state lock is closed");
        }
        var current = attributes(directory);
        if (!current.isDirectory() || !directory.equals(directory.toRealPath())
                || !Objects.equals(directoryKey, current.fileKey())
                || (directoryKey == null && !directoryCreatedAt.equals(current.creationTime()))) {
            throw new IOException("Slimdeo's state directory was replaced");
        }
    }

    private static void requireRegularIfPresent(Path file) throws IOException {
        try {
            if (!attributes(file).isRegularFile()) {
                throw new IOException("Invalid state file: " + file.getFileName());
            }
        } catch (NoSuchFileException missing) {
            // Reserved state file can be created by the current holder of the lock.
        }
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static void closeAfterFailure(FileChannel channel, Throwable failure) {
        if (channel == null) {
            return;
        }
        try {
            channel.close();
        } catch (IOException closeFailure) {
            failure.addSuppressed(closeFailure);
        }
    }

    @Override
    public void close() throws IOException {
        try {
            lockChannel.close();
        } finally {
            JVM_LOCKS.remove(lockPath, lockOwner);
        }
    }
}
