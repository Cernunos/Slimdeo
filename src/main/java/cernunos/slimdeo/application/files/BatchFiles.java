// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.files;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import cernunos.slimdeo.domain.batch.FileIdentity;

/** File discovery and destination checks for a conversion batch. */
public interface BatchFiles {
    List<String> VIDEO_EXTENSIONS = List.of("mkv", "mp4", "mov", "webm", "avi", "wmv", "asf");

    static boolean hasVideoExtension(Path path) {
        if (path.getFileName() == null) {
            return false;
        }
        String fileName = path.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        return dot >= 0 && VIDEO_EXTENSIONS.contains(fileName.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    enum OutputStatus { AVAILABLE, EXISTS, UNAVAILABLE }

    enum PublishedOutputStatus { MATCHES, MISSING, REPLACED, UNAVAILABLE }

    record ScanProgress(long directoriesVisited, long filesVisited, long videosFound) {
        public ScanProgress plus(ScanProgress other) {
            return new ScanProgress(directoriesVisited + other.directoriesVisited,
                    filesVisited + other.filesVisited, videosFound + other.videosFound);
        }
    }

    record ScanIssue(Path path, Reason reason) {
        public enum Reason { UNAVAILABLE, REDIRECTED, OUTPUT_DIRECTORY, WORK_DIRECTORY }
    }

    record ScanResult(List<Path> sources, List<ScanIssue> issues, ScanProgress progress) {
        public ScanResult {
            sources = List.copyOf(sources);
            issues = List.copyOf(issues);
        }
    }

    /** Reports progress on the calling thread, retaining readable siblings when a branch cannot be visited. */
    default ScanResult scan(Path directory, boolean recursive, Set<Path> excludedOutputRoots,
                            Consumer<ScanProgress> onProgress) throws InterruptedException {
        return scan(directory, recursive, excludedOutputRoots, onProgress, BatchFiles::hasVideoExtension);
    }

    @FunctionalInterface
    interface CandidateSelector {
        boolean include(Path candidate) throws InterruptedException;
    }

    /** Applies a content selection rule only to regular files reached by the safe traversal. */
    ScanResult scan(Path directory, boolean recursive, Set<Path> excludedOutputRoots,
                    Consumer<ScanProgress> onProgress, CandidateSelector selector) throws InterruptedException;

    /** Resolves the output exclusion that can actually affect this folder traversal. */
    default Optional<Path> scanOutputExclusion(Path directory, boolean recursive, Optional<Path> outputRoot) {
        return outputRoot.filter(path -> recursive && path.startsWith(directory) && !path.equals(directory));
    }

    default List<Path> scan(Path directory, boolean recursive, Optional<Path> excludedOutputRoot)
            throws InterruptedException {
        return scan(directory, recursive, excludedOutputRoot.map(Set::of).orElseGet(Set::of), ignored -> {}).sources();
    }

    boolean isImportDirectory(Path input) throws IOException;

    Optional<FileIdentity> sourceIdentity(Path source) throws IOException;

    /** Hashes a regular file without following a symbolic link. */
    default String sha256(Path file) throws IOException, InterruptedException {
        return sha256(file, ignored -> { });
    }

    /** Observes the same integrity pass when measurements are available. */
    String sha256(Path file, Consumer<ReadProgress> progress) throws IOException, InterruptedException;

    /** Returns the digest only if the direct file still has its discovery identity. */
    default Optional<String> sourceFingerprint(Path source, FileIdentity observed) throws IOException, InterruptedException {
        return sourceFingerprint(source, observed, ignored -> { });
    }

    /** Observes the same existing fingerprint, preserving identity validation. */
    default Optional<String> sourceFingerprint(Path source, FileIdentity observed, Consumer<ReadProgress> progress)
            throws IOException, InterruptedException {
        if (sourceIdentity(source).filter(observed::equals).isEmpty()) {
            return Optional.empty();
        }
        String fingerprint = sha256(source, progress);
        return sourceIdentity(source).filter(observed::equals).map(ignored -> fingerprint);
    }

    /** Checks a proposed path without creating any files or directories. */
    OutputStatus inspectOutput(Path root, Path destination) throws IOException;

    /** Rechecks an approved destination against the verified content recorded for the row. */
    default PublishedOutputStatus inspectPublishedOutput(Path root, Path destination, String expectedSha256, long expectedBytes)
            throws InterruptedException {
        return inspectPublishedOutput(root, destination, expectedSha256, expectedBytes, ignored -> { });
    }

    PublishedOutputStatus inspectPublishedOutput(Path root, Path destination, String expectedSha256,
                                                 long expectedBytes, Consumer<ReadProgress> read) throws InterruptedException;

    /** Validates the approved path again and creates missing directories below its root. */
    void prepareOutput(Path root, Path destination) throws IOException, InterruptedException;
}
