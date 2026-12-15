// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.domain.batch.FileIdentity;

/** Discovers local sources and checks output paths without following directory redirections. */
public final class LocalBatchFiles implements BatchFiles {
    @Override
    public ScanResult scan(Path directory, boolean recursive, Set<Path> excludedOutputRoots,
                           Consumer<ScanProgress> onProgress, CandidateSelector selector) throws InterruptedException {
        checkInterrupted();
        Path root = absolutePath(directory);
        Path realRoot;
        try {
            var info = attributes(root);
            if (info.isSymbolicLink()) {
                return skippedRoot(root, ScanIssue.Reason.REDIRECTED);
            }
            if (!info.isDirectory()) {
                return skippedRoot(root, ScanIssue.Reason.UNAVAILABLE);
            }
            realRoot = root.toRealPath();
            if (!LocalPaths.resolvesDirectly(root, realRoot)) {
                return skippedRoot(root, ScanIssue.Reason.REDIRECTED);
            }
        } catch (IOException | SecurityException inaccessible) {
            checkInterrupted();
            return skippedRoot(root, ScanIssue.Reason.UNAVAILABLE);
        }
        Set<Path> excluded = recursive ? excludedOutputRoots.stream()
                .flatMap(path -> effectiveOutputExclusion(realRoot, path).stream())
                .collect(Collectors.toUnmodifiableSet()) : Set.of();
        var scan = new DirectoryScan(excluded, onProgress, selector);
        try {
            Files.walkFileTree(root, Set.of(), recursive ? Integer.MAX_VALUE : 1, scan);
        } catch (IOException | SecurityException inaccessible) {
            scan.recordIssue(root, ScanIssue.Reason.UNAVAILABLE);
        }
        checkInterrupted();
        return scan.result();
    }

    @Override
    public Optional<Path> scanOutputExclusion(Path directory, boolean recursive, Optional<Path> outputRoot) {
        if (!recursive || outputRoot.isEmpty()) {
            return Optional.empty();
        }
        return directDirectoryIfAccessible(directory)
                .flatMap(root -> effectiveOutputExclusion(root, outputRoot.orElseThrow()));
    }

    private static Optional<Path> effectiveOutputExclusion(Path root, Path outputRoot) {
        return directDirectoryIfAccessible(outputRoot).filter(path -> {
            if (!path.startsWith(root) || path.equals(root) || isStagingDirectory(root)) {
                return false;
            }
            for (Path component : root.relativize(path)) {
                if (isStagingDirectory(component)) {
                    return false;
                }
            }
            return true;
        });
    }

    private static ScanResult skippedRoot(Path root, ScanIssue.Reason reason) {
        return new ScanResult(List.of(), List.of(new ScanIssue(root, reason)), new ScanProgress(0, 0, 0));
    }

    private static final class DirectoryScan extends SimpleFileVisitor<Path> {
        private static final int PROGRESS_INTERVAL = 64;

        private final Set<Path> excluded;
        private final Consumer<ScanProgress> onProgress;
        private final CandidateSelector selector;
        private final List<Path> videos = new ArrayList<>();
        private final List<ScanIssue> issues = new ArrayList<>();
        private long directoriesVisited;
        private long filesVisited;
        private int visitsSinceUpdate = PROGRESS_INTERVAL - 1;

        private DirectoryScan(Set<Path> excluded, Consumer<ScanProgress> onProgress, CandidateSelector selector) {
            this.excluded = excluded;
            this.onProgress = onProgress;
            this.selector = selector;
        }

        @Override
        public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes info) {
            if (Thread.currentThread().isInterrupted()) {
                return FileVisitResult.TERMINATE;
            }
            directoriesVisited++;
            reportVisit();
            if (Thread.currentThread().isInterrupted()) {
                return FileVisitResult.TERMINATE;
            }
            if (isStagingDirectory(path)) {
                return skip(path, ScanIssue.Reason.WORK_DIRECTORY);
            }
            try {
                Path realPath = path.toRealPath();
                if (!info.isDirectory() || !LocalPaths.resolvesDirectly(path, realPath)) {
                    return skip(path, ScanIssue.Reason.REDIRECTED);
                }
                if (excluded.contains(realPath)) {
                    return skip(path, ScanIssue.Reason.OUTPUT_DIRECTORY);
                }
            } catch (IOException | SecurityException inaccessible) {
                return skip(path, ScanIssue.Reason.UNAVAILABLE);
            }
            return continueUnlessInterrupted();
        }

        @Override
        public FileVisitResult visitFile(Path path, BasicFileAttributes info) {
            if (Thread.currentThread().isInterrupted()) {
                return FileVisitResult.TERMINATE;
            }
            // Directories encountered at the depth limit are left unopened by design.
            if (!info.isDirectory()) {
                filesVisited++;
                if (info.isSymbolicLink()) {
                    recordIssue(path, ScanIssue.Reason.REDIRECTED);
                } else if (info.isRegularFile() || WindowsCloudFiles.status(path) != WindowsCloudFiles.Status.OTHER) {
                    try {
                        if (selector.include(path)) {
                            videos.add(path);
                        }
                    } catch (InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                        return FileVisitResult.TERMINATE;
                    }
                }
                reportVisit();
            }
            return continueUnlessInterrupted();
        }

        @Override
        public FileVisitResult visitFileFailed(Path path, IOException failure) {
            recordIssue(path, ScanIssue.Reason.UNAVAILABLE);
            return continueUnlessInterrupted();
        }

        @Override
        public FileVisitResult postVisitDirectory(Path path, IOException failure) {
            if (failure != null) {
                recordIssue(path, ScanIssue.Reason.UNAVAILABLE);
            }
            return continueUnlessInterrupted();
        }

        private FileVisitResult skip(Path path, ScanIssue.Reason reason) {
            recordIssue(path, reason);
            return FileVisitResult.SKIP_SUBTREE;
        }

        private void recordIssue(Path path, ScanIssue.Reason reason) {
            issues.add(new ScanIssue(path, reason));
        }

        private void reportVisit() {
            if (++visitsSinceUpdate == PROGRESS_INTERVAL) {
                visitsSinceUpdate = 0;
                onProgress.accept(progress());
            }
        }

        private ScanResult result() throws InterruptedException {
            var sources = videos.stream().sorted(Comparator.comparing(Path::toString)).toList();
            checkInterrupted();
            var progress = progress();
            onProgress.accept(progress);
            checkInterrupted();
            return new ScanResult(sources, issues, progress);
        }

        private ScanProgress progress() {
            return new ScanProgress(directoriesVisited, filesVisited, videos.size());
        }

        private static FileVisitResult continueUnlessInterrupted() {
            return Thread.currentThread().isInterrupted() ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
        }
    }

    @Override
    public boolean isImportDirectory(Path input) throws IOException {
        Path path = absolutePath(input);
        try {
            return isDirectDirectory(path, attributes(path));
        } catch (NoSuchFileException missing) {
            return false;
        }
    }

    @Override
    public Optional<FileIdentity> sourceIdentity(Path source) throws IOException {
        Path path = absolutePath(source);
        var status = WindowsCloudFiles.requireLocal(path);
        try {
            BasicFileAttributes info = attributes(path);
            return info.isRegularFile() || status == WindowsCloudFiles.Status.LOCAL_CLOUD_FILE
                    ? Optional.of(fileIdentity(path, info)) : Optional.empty();
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        }
    }

    @Override
    public String sha256(Path file, Consumer<ReadProgress> progress) throws IOException, InterruptedException {
        WindowsCloudFiles.requireLocal(absolutePath(file));
        return WorkspaceSource.sha256OfRegularFile(file, progress);
    }

    @Override
    public Optional<String> sourceFingerprint(Path source, FileIdentity observed)
            throws IOException, InterruptedException {
        checkInterrupted();
        Path path = absolutePath(source);
        Path parent = path.getParent();
        if (parent == null || WindowsCloudFiles.needsDownload(path) || !LocalPaths.resolvesDirectly(path, observed.canonicalPath())) {
            return Optional.empty();
        }
        requireDirectDirectory(parent);
        var directory = DirectoryIdentity.read(parent);
        if (sourceIdentity(path).filter(observed::equals).isEmpty()) {
            return Optional.empty();
        }
        var fingerprint = fingerprintUnchanged(path, observed, ignored -> { });
        checkInterrupted();
        requireDirectDirectory(parent);
        return directory.equals(DirectoryIdentity.read(parent)) ? fingerprint : Optional.empty();
    }

    @Override
    public OutputStatus inspectOutput(Path root, Path destination) {
        Path output = absolutePath(destination);
        try {
            Path parent = existingOutputParent(absolutePath(root), output);
            if (exists(output)) {
                return OutputStatus.EXISTS;
            }
            return Files.isWritable(parent) ? OutputStatus.AVAILABLE : OutputStatus.UNAVAILABLE;
        } catch (IOException | SecurityException inaccessible) {
            return OutputStatus.UNAVAILABLE;
        }
    }

    @Override
    public PublishedOutputStatus inspectPublishedOutput(Path root, Path destination, String expectedSha256,
                                                        long expectedBytes, Consumer<ReadProgress> read) throws InterruptedException {
        checkInterrupted();
        Path approvedRoot = absolutePath(root);
        Path output = absolutePath(destination);
        try {
            Path parent = existingOutputParent(approvedRoot, output);
            if (!parent.equals(output.getParent())) {
                return PublishedOutputStatus.MISSING;
            }
            var before = DirectoryIdentity.read(parent);
            var observed = inspectPublishedFile(output, expectedSha256, expectedBytes, read);
            checkInterrupted();
            // The verification is only meaningful at the approved path on the same directory.
            if (parent.equals(existingOutputParent(approvedRoot, output))
                    && before.equals(DirectoryIdentity.read(parent))) {
                return observed;
            }
        } catch (IOException | SecurityException | UnsupportedOperationException inaccessible) {
            checkInterrupted();
        }
        return PublishedOutputStatus.UNAVAILABLE;
    }

    @Override
    public void prepareOutput(Path root, Path destination) throws IOException, InterruptedException {
        checkInterrupted();
        Path output = absolutePath(destination);
        try {
            Path parent = existingOutputParent(absolutePath(root), output);
            requireAbsent(output);
            if (!parent.equals(output.getParent())) {
                createOutputSubdirectories(parent, parent.relativize(output.getParent()));
            }
            checkInterrupted();
            requireDirectDirectory(output.getParent());
            requireAbsent(output);
        } catch (FileAlreadyExistsException | ConversionPreflightException failure) {
            throw failure;
        } catch (IOException | SecurityException inaccessible) {
            throw new ConversionPreflightException(Reason.DESTINATION_UNAVAILABLE, inaccessible);
        }
    }

    private PublishedOutputStatus inspectPublishedFile(Path output, String expectedSha256, long expectedBytes,
                                                       Consumer<ReadProgress> read) throws IOException, InterruptedException {
        BasicFileAttributes info;
        try {
            info = attributes(output);
        } catch (NoSuchFileException missing) {
            return PublishedOutputStatus.MISSING;
        }
        if (!info.isRegularFile() || info.size() != expectedBytes) {
            return PublishedOutputStatus.REPLACED;
        }
        var before = fileIdentity(output, info);
        if (!LocalPaths.resolvesDirectly(output, before.canonicalPath())) {
            return PublishedOutputStatus.REPLACED;
        }
        return fingerprintUnchanged(output, before, read)
                .map(actual -> expectedSha256.equals(actual) ? PublishedOutputStatus.MATCHES : PublishedOutputStatus.REPLACED)
                .orElse(PublishedOutputStatus.UNAVAILABLE);
    }

    private Optional<String> fingerprintUnchanged(Path path, FileIdentity before, Consumer<ReadProgress> read)
            throws IOException, InterruptedException {
        String fingerprint = sha256(path, read);
        return sourceIdentity(path).filter(before::equals).map(ignored -> fingerprint);
    }

    static Path existingOutputParent(Path root, Path output) throws IOException {
        if (output.equals(root) || !output.startsWith(root)) {
            throw new ConversionPreflightException(Reason.DESTINATION_UNAVAILABLE);
        }
        requireDirectDirectory(root);
        Path current = root;
        Path parent = output.getParent();
        while (!current.equals(parent)) {
            Path child = current.resolve(current.relativize(parent).getName(0));
            try {
                requireDirectDirectory(child);
            } catch (NoSuchFileException missing) {
                return current;
            }
            current = child;
        }
        return current;
    }

    private static void createOutputSubdirectories(Path parent, Path missing) throws IOException, InterruptedException {
        Path current = parent;
        for (Path name : missing) {
            checkInterrupted();
            requireDirectDirectory(current);
            Path child = current.resolve(name);
            try {
                Files.createDirectory(child);
            } catch (FileAlreadyExistsException concurrentCreation) {
                // Another operation can create the same approved directory first.
            }
            requireDirectDirectory(child);
            current = child;
        }
    }

    private static void requireDirectDirectory(Path path) throws IOException {
        if (!isDirectDirectory(path, attributes(path))) {
            throw new ConversionPreflightException(Reason.DESTINATION_UNAVAILABLE);
        }
    }

    private static boolean isDirectDirectory(Path path, BasicFileAttributes info) throws IOException {
        return info.isDirectory() && LocalPaths.resolvesDirectly(path, path.toRealPath());
    }

    private static Optional<Path> directDirectoryIfAccessible(Path path) {
        try {
            Path realPath = path.toRealPath();
            return attributes(path).isDirectory() && LocalPaths.resolvesDirectly(path, realPath)
                    ? Optional.of(realPath) : Optional.empty();
        } catch (IOException | SecurityException inaccessible) {
            return Optional.empty();
        }
    }

    private static void requireAbsent(Path destination) throws IOException {
        if (exists(destination)) {
            throw new FileAlreadyExistsException(destination.toString());
        }
    }

    private static boolean exists(Path path) throws IOException {
        try {
            attributes(path);
            return true;
        } catch (NoSuchFileException missing) {
            return false;
        }
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static FileIdentity fileIdentity(Path path, BasicFileAttributes info) throws IOException {
        return new FileIdentity(path.toRealPath(), Optional.ofNullable(info.fileKey()).map(Object::toString),
                info.size(), info.lastModifiedTime().toInstant(), info.creationTime().toInstant());
    }

    private record DirectoryIdentity(Object key, FileTime createdAt) {
        private static DirectoryIdentity read(Path path) throws IOException {
            var info = attributes(path);
            if (!info.isDirectory()) {
                throw new IOException("The output parent was replaced");
            }
            Object key = info.fileKey();
            return new DirectoryIdentity(key, key == null ? info.creationTime() : null);
        }
    }

    private static Path absolutePath(Path path) {
        return path.toAbsolutePath().normalize();
    }

    private static boolean isStagingDirectory(Path path) {
        return path.getFileName() != null
                && path.getFileName().toString().toLowerCase(Locale.ROOT).startsWith(".slimdeo-");
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Batch file operation interrupted");
        }
    }
}
