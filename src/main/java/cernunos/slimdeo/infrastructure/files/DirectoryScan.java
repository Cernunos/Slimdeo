// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import cernunos.slimdeo.application.execution.WorkerWait;
import cernunos.slimdeo.application.execution.WorkerWait.Kind;
import cernunos.slimdeo.application.files.BatchFiles.CandidateSelector;
import cernunos.slimdeo.application.files.BatchFiles.ScanIssue;
import cernunos.slimdeo.application.files.BatchFiles.ScanProgress;
import cernunos.slimdeo.application.files.BatchFiles.ScanResult;

/** Processes one folder at a time, starting with the selected folder. */
final class DirectoryScan {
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

    ScanResult scan(Path root, boolean recursive) throws InterruptedException {
        Deque<Path> pending = new ArrayDeque<>();
        pending.addLast(root);
        while (!pending.isEmpty()) {
            LocalBatchFiles.checkInterrupted();
            scanFolder(pending.removeFirst(), recursive, pending);
        }
        return result();
    }

    private void scanFolder(Path folder, boolean recursive, Deque<Path> pending) throws InterruptedException {
        directoriesVisited++;
        reportVisit();
        LocalBatchFiles.checkInterrupted();
        try {
            if (canOpen(folder)) {
                try (var entries = WorkerWait.during(Kind.FILE_METADATA, () -> Files.newDirectoryStream(folder))) {
                    if (hasDirectPath(folder)) {
                        scanEntries(entries, recursive, pending);
                    }
                }
            }
        } catch (IOException | DirectoryIteratorException | SecurityException inaccessible) {
            LocalBatchFiles.checkInterrupted();
            recordIssue(folder, ScanIssue.Reason.UNAVAILABLE);
        }
    }

    private boolean canOpen(Path folder) throws IOException {
        if (LocalBatchFiles.isStagingDirectory(folder)) {
            return skipFolder(folder, ScanIssue.Reason.WORK_DIRECTORY);
        }
        var attributes = LocalBatchFiles.attributes(folder);
        if (attributes.isSymbolicLink()) {
            return skipFolder(folder, ScanIssue.Reason.REDIRECTED);
        }
        if (!attributes.isDirectory()) {
            return skipFolder(folder, ScanIssue.Reason.UNAVAILABLE);
        }
        return hasDirectPath(folder);
    }

    private boolean hasDirectPath(Path folder) throws IOException {
        Path realPath = folder.toRealPath();
        if (!LocalPaths.resolvesDirectly(folder, realPath)) {
            return skipFolder(folder, ScanIssue.Reason.REDIRECTED);
        }
        if (excluded.contains(realPath)) {
            return skipFolder(folder, ScanIssue.Reason.OUTPUT_DIRECTORY);
        }
        return true;
    }

    private void scanEntries(DirectoryStream<Path> entries, boolean recursive, Deque<Path> pending)
            throws InterruptedException {
        var iterator = entries.iterator();
        while (true) {
            LocalBatchFiles.checkInterrupted();
            if (!WorkerWait.during(Kind.FILE_METADATA, iterator::hasNext)) {
                return;
            }
            Path entry = iterator.next();
            BasicFileAttributes attributes;
            try {
                attributes = LocalBatchFiles.attributes(entry);
            } catch (IOException | SecurityException inaccessible) {
                recordIssue(entry, ScanIssue.Reason.UNAVAILABLE);
                continue;
            }
            if (attributes.isDirectory() && !attributes.isSymbolicLink()) {
                if (recursive) {
                    pending.addLast(entry);
                }
            } else {
                inspectFile(entry, attributes);
            }
        }
    }

    private void inspectFile(Path path, BasicFileAttributes attributes) throws InterruptedException {
        filesVisited++;
        if (attributes.isSymbolicLink()) {
            recordIssue(path, ScanIssue.Reason.REDIRECTED);
        } else if ((attributes.isRegularFile() || WindowsCloudFiles.status(path) != WindowsCloudFiles.Status.OTHER)
                && selector.include(path)) {
            videos.add(path);
        }
        reportVisit();
    }

    private boolean skipFolder(Path path, ScanIssue.Reason reason) {
        recordIssue(path, reason);
        return false;
    }

    private void recordIssue(Path path, ScanIssue.Reason reason) {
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

    private ScanResult result() throws InterruptedException {
        LocalBatchFiles.checkInterrupted();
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
}
