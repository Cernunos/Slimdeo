// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Pattern;

/** Durable ownership for the private work directory of an output conversion. */
final class WorkspaceRecovery {
    private static final Pattern NAME = Pattern.compile("workspace-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.properties");
    private static final Pattern STAGING_DIRECTORY = Pattern.compile("\\.slimdeo-[0-9]+");
    private static final String OWNER = ".workspace-owner";
    private static final int MAX_RECORD_BYTES = 64 * 1024;
    private static final ConcurrentMap<Path, Claim> ACTIVE = new ConcurrentHashMap<>();
    private final Path registry;

    WorkspaceRecovery(Path stateDirectory) {
        registry = stateDirectory.toAbsolutePath().normalize().resolve("workspaces");
    }

    Registration register(Path directory) throws IOException {
        var claim = new Claim(directory, UUID.randomUUID(), DirectoryStamp.read(directory),
                DirectoryStamp.read(directory.getParent()), Worker.current(ProcessHandle.current()));
        Path marker = claim.marker();
        Path anchor = claim.anchor();
        Path createdMarker = null;
        boolean createdAnchor = false;
        try (var state = LocalStateFiles.open(registry)) {
            try (var channel = FileChannel.open(marker, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS)) {
                createdMarker = marker;
                write(channel, claim.token().toString());
            }
            Files.createLink(anchor, marker);
            createdAnchor = true;
            claim.requireOwned();
            state.replace(claim.recordName(), claim.properties(), MAX_RECORD_BYTES);
        } catch (IOException | RuntimeException failure) {
            try {
                claim.requireDirectories();
                if (createdAnchor && claim.markerMatchesAnchor()) {
                    Files.delete(anchor);
                }
                if (createdMarker != null && containsToken(createdMarker, claim.token())) {
                    Files.delete(createdMarker);
                }
            } catch (IOException | SecurityException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
        ACTIVE.put(directory, claim);
        return new Registration(claim);
    }

    void recover() throws InterruptedException {
        checkInterrupted();
        try {
            if (!Files.notExists(registry, LinkOption.NOFOLLOW_LINKS)) {
                recoverRecorded();
            }
        } catch (IOException | SecurityException unavailable) {
            // Optional cleanup cannot make the saved batch unavailable.
        }
        checkInterrupted();
    }

    private void recoverRecorded() throws IOException, InterruptedException {
        try (var state = LocalStateFiles.open(registry)) {
            for (String name : state.names(NAME.asMatchPredicate())) {
                checkInterrupted();
                try {
                    var data = state.read(name, MAX_RECORD_BYTES);
                    if (data.isPresent()) {
                        Claim claim = Claim.parse(data.orElseThrow());
                        if (name.equals(claim.recordName()) && !ACTIVE.containsKey(claim.directory())
                                && claim.worker().definitelyStopped() && claim.remove(true)) {
                            state.delete(name);
                        }
                    }
                } catch (IOException | IllegalArgumentException | DateTimeException | SecurityException unsafe) {
                    // A missing volume, replaced directory or damaged claim is left untouched for a later recovery.
                }
            }
        }
    }

    void forget() throws IOException {
        if (Files.notExists(registry, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (var state = LocalStateFiles.open(registry)) {
            for (String name : state.names(NAME.asMatchPredicate())) {
                state.delete(name);
            }
            state.clearTemporary();
        }
    }

    static Optional<Claim> activeFor(Path workDirectory) {
        Path directory = workDirectory.toAbsolutePath().normalize();
        while (directory != null) {
            Claim claim = ACTIVE.get(directory);
            if (claim != null) {
                return Optional.of(claim);
            }
            directory = directory.getParent();
        }
        return Optional.empty();
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Workspace recovery interrupted");
        }
    }

    final class Registration {
        private final Claim claim;

        private Registration(Claim claim) {
            this.claim = claim;
        }

        void close() throws IOException {
            ACTIVE.remove(claim.directory(), claim);
            boolean interrupted = Thread.interrupted();
            try {
                if (!claim.remove(false)) {
                    throw new IOException("The conversion workspace is still in use");
                }
                try (var state = LocalStateFiles.open(registry)) {
                    state.delete(claim.recordName());
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    record Claim(Path directory, UUID token, DirectoryStamp directoryStamp, DirectoryStamp parentStamp, Worker worker) {
        Claim {
            if (!directory.isAbsolute() || !directory.equals(directory.normalize()) || directory.getParent() == null
                    || !STAGING_DIRECTORY.matcher(directory.getFileName().toString()).matches()) {
                throw new IllegalArgumentException("Invalid conversion workspace path");
            }
        }

        static Claim parse(Properties data) {
            if (!"1".equals(data.getProperty("schema"))) {
                throw new IllegalArgumentException("Unknown workspace record schema");
            }
            return new Claim(Path.of(required(data, "directory")), UUID.fromString(required(data, "token")),
                    DirectoryStamp.parse(data, "stage"), DirectoryStamp.parse(data, "parent"),
                    Worker.parse(required(data, "worker")));
        }

        Properties properties() {
            var result = new Properties();
            result.setProperty("schema", "1");
            result.setProperty("directory", directory.toString());
            result.setProperty("token", token.toString());
            directoryStamp.encode(result, "stage");
            parentStamp.encode(result, "parent");
            result.setProperty("worker", worker.encode());
            return result;
        }

        String recordName() {
            return "workspace-" + token + ".properties";
        }

        Path marker() {
            return directory.resolve(OWNER);
        }

        Path anchor() {
            return directory.resolveSibling(directory.getFileName() + ".owner");
        }

        void requireDirectories() throws IOException {
            parentStamp.require(directory.getParent());
            directoryStamp.require(directory);
        }

        void requireOwned() throws IOException {
            requireDirectories();
            if (!markerMatchesAnchor()) {
                throw new IOException("The workspace ownership marker changed");
            }
        }

        private boolean markerMatchesAnchor() throws IOException {
            // These names must still be hard links to the same marker on the destination volume.
            // This also proves ownership on providers that do not return a file key for directories.
            return containsToken(anchor(), token) && containsToken(marker(), token) && Files.isSameFile(anchor(), marker());
        }

        private boolean remove(boolean recovering) throws IOException {
            parentStamp.require(directory.getParent());
            try {
                attributes(directory);
            } catch (NoSuchFileException absent) {
                deleteAnchor();
                return true;
            }
            requireOwned();
            if (WorkspaceMediaCommand.mayStillBeRunning(directory)) {
                return false;
            }
            if (!OwnedWorkspaceTree.remove(this, recovering)) {
                return false;
            }
            deleteAnchor();
            return true;
        }

        private void deleteAnchor() throws IOException {
            parentStamp.require(directory.getParent());
            try {
                if (containsToken(anchor(), token)) {
                    Files.delete(anchor());
                }
            } catch (NoSuchFileException alreadyRemoved) {
                // Cleanup of a missing directory can run again after an interrupted recovery.
            }
        }
    }

    record Worker(long pid) {
        Worker {
            if (pid <= 0) {
                throw new IllegalArgumentException("Invalid process identity");
            }
        }

        static Worker current(ProcessHandle process) {
            return new Worker(process.pid());
        }

        static Worker parse(String encoded) {
            return new Worker(Long.parseLong(encoded));
        }

        String encode() {
            return Long.toString(pid);
        }

        boolean definitelyStopped() {
            // A live PID could still own the workspace. A reused PID is also left alone.
            return ProcessHandle.of(pid).filter(ProcessHandle::isAlive).isEmpty();
        }
    }

    record DirectoryStamp(String key, Instant created) {
        static DirectoryStamp read(Path path) throws IOException {
            var info = attributes(path);
            if (!LocalPaths.resolvesDirectly(path, path.toRealPath())) {
                throw new IOException("The workspace directory was redirected or replaced");
            }
            return from(info);
        }

        static DirectoryStamp from(BasicFileAttributes info) throws IOException {
            if (!info.isDirectory() || info.isOther()) {
                throw new IOException("The workspace directory was redirected or replaced");
            }
            return new DirectoryStamp(Objects.toString(info.fileKey(), ""), info.creationTime().toInstant());
        }

        static DirectoryStamp parse(Properties data, String prefix) {
            return new DirectoryStamp(required(data, prefix + ".key"), Instant.parse(required(data, prefix + ".created")));
        }

        void encode(Properties data, String prefix) {
            data.setProperty(prefix + ".key", key);
            data.setProperty(prefix + ".created", created.toString());
        }

        void require(Path path) throws IOException {
            require(read(path));
        }

        void require(DirectoryStamp current) throws IOException {
            if (!key.equals(current.key()) || (key.isEmpty() && !created.equals(current.created()))) {
                throw new IOException("The workspace directory identity changed");
            }
        }
    }

    static BasicFileAttributes attributes(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    static void write(FileChannel channel, String content) throws IOException {
        ByteBuffer bytes = StandardCharsets.UTF_8.encode(content);
        while (bytes.hasRemaining()) {
            channel.write(bytes);
        }
        channel.force(true);
    }

    private static String required(Properties data, String key) {
        String value = data.getProperty(key);
        if (value == null) {
            throw new IllegalArgumentException("Incomplete workspace record: " + key);
        }
        return value;
    }

    private static boolean containsToken(Path path, UUID token) throws IOException {
        if (!attributes(path).isRegularFile()) {
            return false;
        }
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            return token.toString().equals(new String(input.readNBytes(37), StandardCharsets.UTF_8));
        }
    }
}
