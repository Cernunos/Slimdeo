// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import cernunos.slimdeo.application.batch.PlanAv1Batch.ImportResult;
import cernunos.slimdeo.application.batch.PublishedOutputs.Proof;
import cernunos.slimdeo.application.batch.PublishedOutputs.Snapshot;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.batch.FileIdentity;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VerifiedDraftOutputsTest {
    @TempDir
    Path root;

    private final ObservedFiles files = new ObservedFiles();
    private final List<Proof> history = new ArrayList<>();
    private final List<Set<Path>> historyReads = new ArrayList<>();
    private boolean partial;
    private boolean historyUnavailable;
    private int probes;
    private final PlanAv1Batch planner = new PlanAv1Batch(files, path -> {
        probes++;
        return new VideoContentProbe.Observation(VideoContentProbe.Result.VIDEO, true);
    }, paths -> {
        historyReads.add(paths);
        if (historyUnavailable) {
            throw new IOException("Reports are unavailable");
        }
        return new Snapshot(history, partial);
    });

    @Test
    void matchesRecordedPathSizeAndDigestWithOneReadPerCandidate() throws Exception {
        Path confirmed = media("source-av1.mkv", "verified");
        Path suffixOnly = media("suffix-only-av1.mkv", "verified");
        Path wrongSize = media("resized-av1.mkv", "a new size");
        Path replaced = media("replaced-av1.mkv", "incoming");
        Path moved = media("renamed-av1.mkv", "verified");
        Path unavailable = media("unreadable-av1.mkv", "verified");
        files.unavailable = Optional.of(unavailable);
        history.addAll(List.of(proof(confirmed), proof(unavailable),
                new Proof(confirmed, Files.size(confirmed), "0".repeat(64)),
                new Proof(wrongSize, Files.size(confirmed), files.sha256(confirmed)),
                new Proof(replaced, Files.size(replaced), files.sha256(confirmed)),
                new Proof(root.resolve("previous-location.mkv"), Files.size(moved), files.sha256(confirmed)),
                new Proof(root.resolve("deleted.mkv"), Files.size(confirmed), files.sha256(confirmed))));
        partial = true;
        var events = new ArrayList<RunPreparation>();
        var result = planner.planObserved(request().withExcludedVerifiedOutputs(
                Set.of(confirmed, suffixOnly, wrongSize, replaced, moved, unavailable)), Optional.empty(), events::add);
        var reads = events.stream().filter(event -> event.phase() == RunPreparation.Phase.DISCOVERY_PROOFS)
                .flatMap(event -> event.read().stream()).toList();
        assertTrue(reads.stream().allMatch(read -> read.purpose() == ReadProgress.Purpose.OUTPUT));
        assertTrue(reads.stream().anyMatch(read -> read.bytesRead() == history.getFirst().sizeBytes()));


        assertEquals(Set.of(confirmed), result.verifiedOutputs());
        assertTrue(result.publicationHistoryPartial());
        assertEquals(Map.of(confirmed, 1, replaced, 1, unavailable, 1), files.fingerprintCalls);
        assertEquals(Problem.VERIFIED_OUTPUT_EXCLUDED, row(result, confirmed).problem().orElseThrow());
        assertEquals(5, result.plan().readyCount());
        assertTrue(historyReads.getFirst().containsAll(Set.of(confirmed, suffixOnly, wrongSize, replaced, moved, unavailable)));
        assertEquals(Files.size(confirmed), history.getFirst().sizeBytes());
        assertEquals(files.sha256(confirmed), history.getFirst().sha256());
    }

    @Test
    void editionsReuseProofAndExclusionIsReversibleWithoutDroppingOtherDiagnostics() throws Exception {
        Path original = media("caméra.mkv", "original");
        Path confirmed = media("caméra-av1.mkv", "verified");
        Path other = media("suivant.mkv", "yes");
        history.add(proof(confirmed));
        var request = request();
        var initial = planner.plan(request, ignored -> { });
        var excluded = replan(request.withExcludedVerifiedOutputs(Set.of(confirmed)), initial);

        assertEquals(Optional.of(Problem.DESTINATION_EXISTS), row(excluded, original).problem());
        assertEquals(Optional.of(Problem.VERIFIED_OUTPUT_EXCLUDED), row(excluded, confirmed).problem());
        assertEquals(initial.plan().entries().stream().map(Entry::source).toList(),
                excluded.plan().entries().stream().map(Entry::source).toList());
        assertEquals(row(initial, confirmed).sourceIdentity(), row(excluded, confirmed).sourceIdentity());
        assertEquals(row(initial, confirmed).destination(), row(excluded, confirmed).destination());
        assertTrue(row(excluded, other).ready());
        var included = replan(request, excluded);
        assertEquals(initial.plan(), included.plan());
        assertEquals(1, historyReads.size());
        assertEquals(Map.of(confirmed, 1), files.fingerprintCalls);
        assertEquals(1, files.traversals);
        assertEquals(3, probes);
    }

    @Test
    void excludingAConfirmedRowRecalculatesDestinationCollisionsWithoutReordering() throws Exception {
        Path confirmed = media("source-av1.mkv", "verified");
        Path other = media("source.mkv", "other");
        history.add(proof(confirmed));
        var request = new BatchRequest(List.of(confirmed, other), List.of(), Optional.empty(),
                false, "-av1", Set.of(), Optional.of("collecte-{codec}"), 97);
        var initial = planner.plan(request, ignored -> { });
        assertEquals(Problem.DUPLICATE_DESTINATION, row(initial, other).problem().orElseThrow());
        var excluded = replan(request.withExcludedVerifiedOutputs(Set.of(confirmed)), initial);

        assertEquals(List.of(confirmed, other), excluded.plan().entries().stream().map(Entry::source).toList());
        assertEquals(Problem.VERIFIED_OUTPUT_EXCLUDED, row(excluded, confirmed).problem().orElseThrow());
        assertTrue(row(excluded, other).ready());
        assertEquals(initial.plan(), replan(request, excluded).plan());
    }

    @Test
    void distinguishesStaleSourceFromReportRemovalAndSameSizeReplacementOnRefresh() throws Exception {
        Path replaced = media("replacement-av1.mkv", "verified");
        Path reportRemoved = media("rapport-av1.mkv", "verified");
        Path deleted = media("deleted-av1.mkv", "verified");
        Path moved = media("moved-av1.mkv", "verified");
        history.addAll(List.of(proof(replaced), proof(reportRemoved), proof(deleted), proof(moved)));
        var request = request().withExcludedVerifiedOutputs(Set.of(replaced, reportRemoved, deleted, moved));
        var initial = planner.plan(request, ignored -> { });
        assertEquals(0, initial.plan().readyCount());

        Path incoming = media("incoming", "replaced");
        Files.move(incoming, replaced, StandardCopyOption.REPLACE_EXISTING);
        Path renamed = Files.move(moved, moved.resolveSibling("new location.mkv"));
        Files.delete(deleted);
        history.removeIf(proof -> proof.destination().equals(reportRemoved));

        var cached = replan(request, initial);
        assertEquals(Set.of(reportRemoved), cached.verifiedOutputs());
        assertEquals(Optional.of(Problem.SOURCE_CHANGED), row(cached, replaced).problem());
        assertEquals(Optional.of(Problem.SOURCE_CHANGED), row(cached, deleted).problem());
        assertEquals(Optional.of(Problem.SOURCE_CHANGED), row(cached, moved).problem());
        assertEquals(1, historyReads.size());

        var refreshed = planner.plan(request, ignored -> { });
        assertTrue(refreshed.verifiedOutputs().isEmpty());
        assertFalse(refreshed.publicationHistoryPartial());
        assertEquals(Set.of(replaced, reportRemoved, renamed),
                Set.copyOf(refreshed.plan().entries().stream().map(Entry::source).toList()));
        assertEquals(3, refreshed.plan().readyCount());
        assertEquals(Map.of(replaced, 2, reportRemoved, 1, deleted, 1, moved, 1), files.fingerprintCalls);
    }

    @Test
    void reportFailureLeavesOrdinaryPreviewAvailableAndInterruptedHashPublishesNoInventory() throws Exception {
        Path confirmed = media("sortie-av1.mkv", "verified");
        history.add(proof(confirmed));
        var request = request().withExcludedVerifiedOutputs(Set.of(confirmed));
        var initial = planner.plan(request, ignored -> { });
        files.cancelFingerprint = true;
        assertThrows(InterruptedException.class, () -> planner.plan(request, ignored -> { }));
        assertEquals(Set.of(confirmed), replan(request, initial).verifiedOutputs());

        files.cancelFingerprint = false;
        historyUnavailable = true;
        var refreshed = planner.plan(request, ignored -> { });
        assertTrue(refreshed.publicationHistoryPartial());
        assertTrue(refreshed.verifiedOutputs().isEmpty());
        assertTrue(row(refreshed, confirmed).ready());
        assertEquals(Map.of(confirmed, 2), files.fingerprintCalls);
    }

    private Path media(String name, String content) throws IOException {
        return Files.writeString(root.resolve(name), content);
    }

    private Proof proof(Path path) throws Exception {
        return new Proof(path, Files.size(path), files.sha256(path));
    }

    private BatchRequest request() {
        return new BatchRequest(List.of(), List.of(new BatchRequest.Folder(root, true)), Optional.empty(),
                false, "-av1").withContentSearch(true);
    }

    private ImportResult replan(BatchRequest request, ImportResult previous) throws InterruptedException {
        var result = planner.plan(request, Optional.of(previous.inventory()), ignored -> { });
        assertSame(previous.inventory(), result.inventory());
        return result;
    }

    private static Entry row(ImportResult result, Path path) {
        return result.plan().entries().stream().filter(entry -> entry.source().equals(path)).findFirst().orElseThrow();
    }

    private static final class ObservedFiles implements BatchFiles {
        private final LocalBatchFiles delegate = new LocalBatchFiles();
        private final Map<Path, Integer> fingerprintCalls = new LinkedHashMap<>();
        private Optional<Path> unavailable = Optional.empty();
        private boolean cancelFingerprint;
        private int traversals;

        @Override
        public ScanResult scan(Path directory, boolean recursive, Set<Path> excludedOutputRoots,
                               Consumer<ScanProgress> onProgress, CandidateSelector selector) throws InterruptedException {
            traversals++;
            return delegate.scan(directory, recursive, excludedOutputRoots, onProgress, selector);
        }

        @Override
        public boolean isImportDirectory(Path input) throws IOException {
            return delegate.isImportDirectory(input);
        }

        @Override
        public Optional<FileIdentity> sourceIdentity(Path source) throws IOException {
            return delegate.sourceIdentity(source);
        }

        @Override
        public String sha256(Path file, Consumer<cernunos.slimdeo.application.files.ReadProgress> progress) throws IOException, InterruptedException {
            return delegate.sha256(file, progress);
        }

        @Override
        public Optional<String> sourceFingerprint(Path source, FileIdentity observed, Consumer<ReadProgress> progress)
                throws IOException, InterruptedException {
            fingerprintCalls.merge(source, 1, Integer::sum);
            if (cancelFingerprint) {
                throw new InterruptedException("Cancelled during verification");
            }
            if (unavailable.filter(source::equals).isPresent()) {
                throw new IOException("Cannot read the file");
            }
            return delegate.sourceFingerprint(source, observed, progress);
        }

        @Override
        public OutputStatus inspectOutput(Path root, Path destination) throws IOException {
            return delegate.inspectOutput(root, destination);
        }

        @Override
        public PublishedOutputStatus inspectPublishedOutput(Path root, Path destination, String expectedSha256,
                                                           long expectedBytes, Consumer<cernunos.slimdeo.application.files.ReadProgress> read) throws InterruptedException {
            return delegate.inspectPublishedOutput(root, destination, expectedSha256, expectedBytes, read);
        }

        @Override
        public void prepareOutput(Path root, Path destination) throws IOException, InterruptedException {
            delegate.prepareOutput(root, destination);
        }
    }
}
