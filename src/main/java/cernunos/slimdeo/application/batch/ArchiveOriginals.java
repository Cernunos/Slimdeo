// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import cernunos.slimdeo.application.batch.BatchReportActions.Row;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.files.OriginalArchiveFiles;
import cernunos.slimdeo.application.files.OriginalArchiveFiles.RecoveryRequired;
import cernunos.slimdeo.domain.batch.FileIdentity;

/** Archives originals on explicit request, using the durable proofs of a completed report. */
public final class ArchiveOriginals {
    public enum Outcome {
        MOVED, SOURCE_UNAVAILABLE, SOURCE_CHANGED, SOURCE_IN_USE, OUTPUT_UNAVAILABLE, MOVE_FAILED, RECOVERY_REQUIRED
    }

    public record Item(Path source, Outcome outcome, Optional<Path> detail) { }

    public record Result(Optional<Path> folder, List<Item> items, boolean interrupted) {
        public Result {
            items = List.copyOf(items);
        }
    }

    private final BatchStore store;
    private final BatchReportActions actions;
    private final OriginalArchiveFiles archiveFiles;

    public ArchiveOriginals(BatchStore store, BatchFiles files, OriginalArchiveFiles archiveFiles) {
        this.store = store;
        this.actions = new BatchReportActions(files, Optional.empty());
        this.archiveFiles = archiveFiles;
    }

    public Result archive(UUID batchId, Path parent) throws IOException, InterruptedException {
        try (var locked = store.open()) {
            var report = BatchReportActions.report(locked, batchId);
            if (report.rows().stream().anyMatch(StoredRow::resumable)) {
                throw new BatchStoreException(BatchStoreException.Reason.UNFINISHED);
            }
            return archivePublished(report, waitingSources(locked.load(), batchId), parent);
        }
    }

    private Result archivePublished(StoredBatch report, Set<Path> waiting, Path parent) throws IOException {
        var items = new ArrayList<Item>();
        Path folder = null;
        for (int index = 0; index < report.rows().size(); index++) {
            if (Thread.interrupted()) {
                return new Result(Optional.ofNullable(folder), items, true);
            }
            var row = BatchReportActions.rowAt(report, index);
            if (row.state().phase() != Phase.PUBLISHED) {
                continue;
            }
            if (row.entry().sourceIdentity().map(FileIdentity::canonicalPath).filter(waiting::contains).isPresent()) {
                items.add(new Item(row.entry().source(), Outcome.SOURCE_IN_USE, Optional.empty()));
                continue;
            }
            try {
                var source = requireSource(row);
                actions.requirePublishedOutput(row);
                if (folder == null) {
                    folder = archiveFiles.createArchive(parent);
                }
                items.add(move(folder, row, source));
            } catch (BatchActionException changed) {
                items.add(unavailable(row, changed));
            } catch (InterruptedException stopped) {
                Thread.interrupted();
                return new Result(Optional.ofNullable(folder), items, true);
            }
        }
        return new Result(Optional.ofNullable(folder), items, Thread.interrupted());
    }

    private FileIdentity requireSource(Row row) throws IOException, InterruptedException {
        if (row.state().sourceSha256().isEmpty() || row.entry().sourceIdentity().isEmpty()) {
            throw new BatchActionException(BatchActionException.Reason.SOURCE_UNAVAILABLE);
        }
        return actions.verifiedSource(row);
    }

    private Item move(Path folder, Row row, FileIdentity source) throws InterruptedException {
        Path original = row.entry().source();
        try {
            var archived = archiveFiles.move(folder, source.canonicalPath(), row.state().sourceSha256().orElseThrow(),
                    () -> actions.requirePublishedOutput(row));
            return new Item(original, Outcome.MOVED, Optional.of(archived));
        } catch (RecoveryRequired recovery) {
            return new Item(original, Outcome.RECOVERY_REQUIRED, Optional.of(recovery.receipt()));
        } catch (BatchActionException changed) {
            return unavailable(row, changed);
        } catch (IOException | SecurityException inaccessible) {
            return new Item(original, Outcome.MOVE_FAILED, Optional.empty());
        }
    }

    private static Item unavailable(Row row, BatchActionException change) {
        var outcome = switch (change.reason()) {
            case SOURCE_CHANGED -> Outcome.SOURCE_CHANGED;
            case SOURCE_UNAVAILABLE -> Outcome.SOURCE_UNAVAILABLE;
            default -> Outcome.OUTPUT_UNAVAILABLE;
        };
        return new Item(row.entry().source(), outcome, Optional.empty());
    }

    private static Set<Path> waitingSources(Optional<StoredBatch> active, UUID archivedId) {
        return active.filter(batch -> !batch.id().equals(archivedId)).map(batch ->
                IntStream.range(0, batch.rows().size())
                        .filter(index -> batch.rows().get(index).resumable())
                        .mapToObj(index -> batch.plan().entries().get(index))
                        .map(entry -> entry.sourceIdentity().map(FileIdentity::canonicalPath).orElse(entry.source()))
                        .collect(Collectors.toUnmodifiableSet())).orElseGet(Set::of);
    }

}
