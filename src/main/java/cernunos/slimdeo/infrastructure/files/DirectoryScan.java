// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import cernunos.slimdeo.application.files.BatchFiles.CandidateSelector;
import cernunos.slimdeo.application.files.BatchFiles.ScanIssue;
import cernunos.slimdeo.application.files.BatchFiles.ScanProgress;
import cernunos.slimdeo.application.files.BatchFiles.ScanResult;

/** Safe traversal state and coalesced measurements for one directory scan. */
final class DirectoryScan extends SimpleFileVisitor<Path> {
    private static final int PROGRESS_INTERVAL = 64;

    private final Set<Path> excluded;
    private final Consumer<ScanProgress> onProgress;
    private final CandidateSelector selector;
    private final List<Path> videos = new ArrayList<>();
    private final List<ScanIssue> issues = new ArrayList<>();
    private long directoriesVisited;
    private long filesVisited;
    private int visitsSinceUpdate = PROGRESS_INTERVAL - 1;
    private long lastReported;

    DirectoryScan(Set<Path> excluded, Consumer<ScanProgress> onProgress, CandidateSelector selector) {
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
        if (LocalBatchFiles.isStagingDirectory(path)) {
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

    void recordIssue(Path path, ScanIssue.Reason reason) {
        issues.add(new ScanIssue(path, reason));
    }

    private void reportVisit() {
        long now = System.nanoTime();
        if (++visitsSinceUpdate >= PROGRESS_INTERVAL || now - lastReported >= 500_000_000L) {
            visitsSinceUpdate = 0;
            lastReported = now;
            onProgress.accept(progress());
        }
    }

    ScanResult result() throws InterruptedException {
        var sources = videos.stream().sorted(Comparator.comparing(Path::toString)).toList();
        LocalBatchFiles.checkInterrupted();
        var progress = progress();
        onProgress.accept(progress);
        LocalBatchFiles.checkInterrupted();
        return new ScanResult(sources, issues, progress);
    }

    private ScanProgress progress() {
        return new ScanProgress(directoriesVisited, filesVisited, videos.size());
    }

    private static FileVisitResult continueUnlessInterrupted() {
        return Thread.currentThread().isInterrupted() ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
    }
}
