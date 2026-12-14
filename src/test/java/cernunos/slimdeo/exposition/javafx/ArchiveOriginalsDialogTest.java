// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.batch.ArchiveOriginals.Item;
import cernunos.slimdeo.application.batch.ArchiveOriginals.Outcome;
import cernunos.slimdeo.application.batch.ArchiveOriginals.Result;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.FileIdentity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchiveOriginalsDialogTest {
    @Test
    void enablesTheActionOnlyForCompletedBatchesWithACurrentlyVerifiedOutput() {
        var saved = update(0, State.PUBLISHED, PublishedOutputStatus.MATCHES);
        assertTrue(ArchiveOriginalsDialog.available(snapshot(false, saved)));
        assertFalse(ArchiveOriginalsDialog.available(snapshot(true, saved)));
        assertFalse(ArchiveOriginalsDialog.available(snapshot(false, saved, update(1, State.NOT_RUN, null))));
        assertFalse(ArchiveOriginalsDialog.available(snapshot(false, saved, update(1, State.INTERRUPTED, null))));
        assertFalse(ArchiveOriginalsDialog.available(snapshot(false, update(0, State.PUBLISHED, PublishedOutputStatus.REPLACED))));
        assertFalse(ArchiveOriginalsDialog.available(snapshot(false, update(0, State.PUBLISHED, null))));
        assertFalse(ArchiveOriginalsDialog.available(snapshot(false, update(0, State.REJECTED, null))));
    }

    @Test
    void separatesCompletedAndUnconfirmedMovesAndShowsTheRecoveryReceipt() {
        var archive = Path.of("archive");
        var archivedVideo = archive.resolve("first.mp4");
        var receipt = archive.resolve("original.properties");
        var result = new Result(Optional.of(archive), List.of(
                new Item(Path.of("source", "first.mp4"), Outcome.MOVED, Optional.of(archivedVideo)),
                new Item(Path.of("source", "second.mp4"), Outcome.RECOVERY_REQUIRED, Optional.of(receipt)),
                new Item(Path.of("source", "third.mp4"), Outcome.SOURCE_IN_USE, Optional.empty())), true);

        String report = ArchiveOriginalsDialog.describe(result, new Messages(Locale.FRENCH));
        assertTrue(report.contains("Originaux déplacés 1 · Déplacements non confirmés 2"));
        assertTrue(report.contains("L’archivage a été arrêté."));
        assertTrue(report.contains(archivedVideo.toString()));
        assertTrue(report.contains(receipt.toString()));
        assertTrue(report.contains("L’original est utilisé par un autre lot actif."));
    }

    private static Snapshot snapshot(boolean resumable, Update... updates) {
        var entries = IntStream.range(0, updates.length).mapToObj(ArchiveOriginalsDialogTest::entry).toList();
        return new Snapshot(UUID.randomUUID(), new BatchPlan(entries), 95, List.of(updates), resumable);
    }

    private static BatchPlan.Entry entry(int index) {
        Path root = Path.of("videos").toAbsolutePath();
        Path source = root.resolve(index + ".mp4");
        var identity = new FileIdentity(source, Optional.empty(), 40, Instant.EPOCH, Instant.EPOCH);
        return new BatchPlan.Entry(source, Optional.of(identity), Optional.of(root),
                Optional.of(root.resolve(index + "-av1.mkv")), Optional.empty());
    }

    private static Update update(int index, State state, PublishedOutputStatus status) {
        return new Update(index, state, Optional.empty(), Optional.empty(), Optional.empty(),
                OptionalDouble.empty(), OptionalInt.empty(), Optional.ofNullable(status));
    }
}
