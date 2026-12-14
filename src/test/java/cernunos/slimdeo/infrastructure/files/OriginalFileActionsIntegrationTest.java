// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.batch.OriginalFileActions;
import cernunos.slimdeo.application.batch.OriginalFileActions.Outcome;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.BatchStoreException;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.batch.StoredBatch;
import cernunos.slimdeo.application.batch.StoredRow;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.files.OriginalArchiveFiles;
import cernunos.slimdeo.application.files.OriginalTrashFiles;
import cernunos.slimdeo.domain.batch.BatchPlan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OriginalFileActionsIntegrationTest {
    private static final String ORIGINAL = "Original video data for the archive proof";
    private static final String VERIFIED = "verified MKV";
    private static final String REPLACEMENT = "replaced MKV";

    @TempDir
    Path root;

    private final LocalBatchFiles files = new LocalBatchFiles();
    private LocalBatchStore store;
    private Path outputs;
    private Path archives;

    @BeforeEach
    void prepareDirectories() throws IOException {
        store = new LocalBatchStore(root.resolve("state"));
        outputs = Files.createDirectory(root.resolve("outputs"));
        archives = Files.createDirectory(root.resolve("archive"));
    }

    @Test
    void movesOnlyPublishedOriginalsAndKeepsTheMkvAndReport() throws Exception {
        var saved = record(plan(source("success"), source("rejected")), Phase.PUBLISHED, Phase.REJECTED);
        var source = saved.plan().entries().getFirst().source();
        var output = saved.plan().entries().getFirst().destination().orElseThrow();
        var result = service().archive(saved.id(), archives);

        assertEquals(1, result.items().size());
        var moved = result.items().getFirst();
        assertEquals(Outcome.MOVED, moved.outcome());
        assertFalse(Files.exists(source));
        assertEquals(ORIGINAL, Files.readString(saved.plan().entries().getLast().source()));
        assertEquals(VERIFIED, Files.readString(output));
        var archived = moved.detail().orElseThrow();
        assertTrue(archived.startsWith(result.folder().orElseThrow()));
        assertEquals(ORIGINAL, Files.readString(archived));
        try (var locked = store.open()) {
            assertEquals(saved.rows(), locked.load().orElseThrow().rows());
        }
        assertEquals(Outcome.SOURCE_UNAVAILABLE, service().archive(saved.id(), archives).items().getFirst().outcome());
        Files.move(archived, source);
        assertEquals(ORIGINAL, Files.readString(source));
    }

    @Test
    void keepsTheSourceWhenTheOutputHasBeenReplacedWithTheSameSize() throws Exception {
        var saved = record(plan(source("replaced")), Phase.PUBLISHED);
        var entry = saved.plan().entries().getFirst();
        Files.writeString(entry.destination().orElseThrow(), REPLACEMENT);

        var result = service().archive(saved.id(), archives);

        assertEquals(Outcome.OUTPUT_UNAVAILABLE, result.items().getFirst().outcome());
        assertTrue(result.folder().isEmpty());
        assertEquals(ORIGINAL, Files.readString(entry.source()));
    }

    @Test
    void keepsAReplacedSourceEvenWhenItsSizeHasNotChanged() throws Exception {
        var saved = record(plan(source("new-version")), Phase.PUBLISHED);
        var entry = saved.plan().entries().getFirst();
        String changed = ORIGINAL.replace("Original", "Modified");
        Files.writeString(entry.source(), changed);

        var result = service().archive(saved.id(), archives);

        assertEquals(Outcome.SOURCE_CHANGED, result.items().getFirst().outcome());
        assertTrue(result.folder().isEmpty());
        assertEquals(changed, Files.readString(entry.source()));
    }

    @Test
    void keepsTheSourceWhenTheOutputDisappearsDuringTheMove() throws Exception {
        var saved = record(plan(source("race")), Phase.PUBLISHED);
        var entry = saved.plan().entries().getFirst();
        var filesToArchive = new LocalOriginalArchiveFiles();
        var instrumented = new OriginalArchiveFiles() {
            @Override
            public Path createArchive(Path parent) throws IOException {
                return filesToArchive.createArchive(parent);
            }

            @Override
            public Path move(Path archive, Path source, String fingerprint, Verification verifyOutput)
                    throws IOException, InterruptedException {
                return filesToArchive.move(archive, source, fingerprint, () -> {
                    Files.deleteIfExists(entry.destination().orElseThrow());
                    verifyOutput.verify();
                });
            }
        };

        var result = archiveService(instrumented).archive(saved.id(), archives);

        assertEquals(Outcome.OUTPUT_UNAVAILABLE, result.items().getFirst().outcome());
        assertEquals(ORIGINAL, Files.readString(entry.source()));
    }

    @Test
    void keepsAnArchivedReportsSourceIfAnotherBatchStillNeedsIt() throws Exception {
        Path source = source("shared");
        var archived = record(plan(source), Phase.PUBLISHED);
        try (var locked = store.open()) {
            locked.archiveActive(archived.id(), Instant.now());
        }
        var next = new BatchRequest(List.of(source), List.of(), Optional.of(outputs), false, "-autre");
        var active = record(new PlanAv1Batch(files).plan(next), Phase.PENDING);

        var result = service().archive(archived.id(), archives);

        assertTrue(result.folder().isEmpty());
        assertEquals(Outcome.SOURCE_IN_USE, result.items().getFirst().outcome());
        assertEquals(ORIGINAL, Files.readString(source));
        assertEquals(BatchStoreException.Reason.UNFINISHED, assertThrows(BatchStoreException.class,
                () -> service().archive(active.id(), archives)).reason());
    }

    @Test
    void interruptionReturnsTheCompletedMovesAndKeepsTheRemainingSource() throws Exception {
        var saved = record(plan(source("first"), source("second")), Phase.PUBLISHED, Phase.PUBLISHED);
        var filesToArchive = new LocalOriginalArchiveFiles();
        var moves = new AtomicInteger();
        var instrumented = new OriginalArchiveFiles() {
            @Override
            public Path createArchive(Path parent) throws IOException {
                return filesToArchive.createArchive(parent);
            }

            @Override
            public Path move(Path archive, Path source, String fingerprint, Verification verifyOutput)
                    throws IOException, InterruptedException {
                if (moves.incrementAndGet() == 2) {
                    throw new InterruptedException();
                }
                return filesToArchive.move(archive, source, fingerprint, verifyOutput);
            }
        };

        var result = archiveService(instrumented).archive(saved.id(), archives);

        assertTrue(result.interrupted());
        assertEquals(List.of(Outcome.MOVED), result.items().stream().map(OriginalFileActions.Item::outcome).toList());
        assertFalse(Files.exists(saved.plan().entries().getFirst().source()));
        assertEquals(ORIGINAL, Files.readString(saved.plan().entries().getLast().source()));
        assertEquals(ORIGINAL, Files.readString(result.items().getFirst().detail().orElseThrow()));
    }

    private OriginalFileActions service() {
        return archiveService(new LocalOriginalArchiveFiles());
    }

    private OriginalFileActions archiveService(OriginalArchiveFiles archiveFiles) {
        return new OriginalFileActions(store, files, archiveFiles, (path, fingerprint, verify) -> {
            throw new AssertionError("An archive must leave the Trash untouched");
        });
    }

    @Test
    void sendsOnlyVerifiedOriginalsToTheTrash() throws Exception {
        var saved = record(plan(source("first"), source("second")), Phase.PUBLISHED, Phase.PUBLISHED);
        var first = saved.plan().entries().getFirst();
        var second = saved.plan().entries().getLast();
        Files.writeString(second.destination().orElseThrow(), REPLACEMENT);
        var bin = Files.createDirectory(root.resolve("test-trash"));
        var originals = new OriginalFileActions(store, files, new LocalOriginalArchiveFiles(), (path, hash, verify) -> {
            assertEquals(first.source().toRealPath(), path);
            assertEquals(files.sha256(path), hash);
            verify.verify();
            Files.move(path, bin.resolve(path.getFileName()));
        });

        var result = originals.trash(saved.id());

        assertEquals(List.of(Outcome.TRASHED, Outcome.OUTPUT_UNAVAILABLE),
                result.items().stream().map(OriginalFileActions.Item::outcome).toList());
        assertFalse(Files.exists(first.source()));
        assertEquals(ORIGINAL, Files.readString(second.source()));
        assertEquals(VERIFIED, Files.readString(first.destination().orElseThrow()));
        assertEquals(ORIGINAL, Files.readString(bin.resolve(first.source().getFileName())));
    }

    @Test
    void preservesTheOriginalWhenThereIsNoRecoverableTrash() throws Exception {
        var saved = record(plan(source("no-trash")), Phase.PUBLISHED);
        var originals = new OriginalFileActions(store, files, new LocalOriginalArchiveFiles(), (path, hash, verify) -> {
            throw new OriginalTrashFiles.TrashUnavailable();
        });

        var result = originals.trash(saved.id());

        assertEquals(Outcome.TRASH_UNAVAILABLE, result.items().getFirst().outcome());
        assertEquals(ORIGINAL, Files.readString(saved.plan().entries().getFirst().source()));
    }

    private Path source(String name) throws IOException {
        return Files.writeString(root.resolve(name + ".mp4"), ORIGINAL);
    }

    private BatchPlan plan(Path... sources) throws Exception {
        return new PlanAv1Batch(files).plan(new BatchRequest(List.of(sources), List.of(), Optional.of(outputs),
                false, "-av1"));
    }

    private StoredBatch record(BatchPlan plan, Phase... phases) throws Exception {
        var rows = new ArrayList<StoredRow>();
        for (int index = 0; index < phases.length; index++) {
            rows.add(state(plan.entries().get(index), phases[index]));
        }
        var batch = new StoredBatch(UUID.randomUUID(), 95, plan, rows);
        try (var locked = store.open()) {
            locked.replace(batch);
        }
        return batch;
    }

    private StoredRow state(BatchPlan.Entry entry, Phase phase) throws Exception {
        if (phase != Phase.PUBLISHED) {
            return new StoredRow(phase, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        }
        Path output = Files.writeString(entry.destination().orElseThrow(), VERIFIED);
        var result = new Av1ConversionResult(output, 95, 32, Optional.of(new BigDecimal("97.5")),
                Files.size(entry.source()), Files.size(output), Optional.empty(), false);
        return new StoredRow(phase, Optional.of(result), Optional.of(files.sha256(entry.source())),
                Optional.of(files.sha256(output)), Optional.empty());
    }
}
