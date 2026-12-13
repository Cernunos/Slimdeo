// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.batch.BatchRequest.Folder;
import cernunos.slimdeo.application.batch.VideoContentProbe.Observation;
import cernunos.slimdeo.application.batch.VideoContentProbe.Result;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.files.LocalBatchStore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContentSearchTest {
    @TempDir
    Path root;

    @Test
    void identifiesRenamedVideosAndKeepsBlockedFilesOutOfAnalysisAndConversion() throws Exception {
        var standard = file("a/classique.mp4");
        var renamed = file("a/b/Film.dat");
        var extensionless = file("a/b/Souvenir");
        var avi = file("a/Extrait.avi");
        var wmv = file("a/b/Archive.wmv");
        var unsupported = file("a/format-video.avi");
        var broken = file("a/incomplet.wmv");
        var inconclusive = file("a/index-fin.mp4");
        var misleading = file("a/texte.mp4");
        var cover = file("a/son.mp4");
        var document = file("a/notes.txt");
        var output = Files.createDirectory(root.resolve("sortie"));
        file("sortie/précédent.mp4");
        file("a/.slimdeo-en-cours/intermédiaire.mp4");
        var observed = new ArrayList<Path>();
        var decisions = Map.of(unsupported, Result.UNQUALIFIED, broken, Result.UNREADABLE,
                inconclusive, Result.INCONCLUSIVE, misleading, Result.UNRECOGNIZED, cover, Result.NOT_VIDEO,
                document, Result.UNRECOGNIZED);
        var planner = new PlanAv1Batch(new LocalBatchFiles(), path -> {
            observed.add(path);
            var result = decisions.getOrDefault(path, Result.VIDEO);
            return new Observation(result, result != Result.UNRECOGNIZED);
        });
        var request = new BatchRequest(List.of(), List.of(new Folder(root, true)), Optional.of(output), true, "-av1");

        var fast = planner.plan(request);
        assertTrue(observed.isEmpty());
        assertTrue(fast.entries().stream().map(Entry::source).collect(Collectors.toSet())
                .containsAll(List.of(standard, avi, wmv)));
        assertFalse(fast.entries().stream().map(Entry::source).anyMatch(Set.of(renamed, extensionless)::contains));

        var deep = planner.plan(request.withContentSearch(true), ignored -> { });
        var ready = deep.plan().entries().stream().filter(Entry::ready).map(Entry::source).collect(Collectors.toSet());
        assertEquals(Set.of(standard, renamed, extensionless, avi, wmv), ready);
        assertEquals(ready, deep.discovery().recognized());
        assertEquals(9, deep.discovery().probesStarted());
        assertFalse(deep.discovery().limited());
        assertTrue(observed.stream().noneMatch(path -> path.startsWith(output) || path.toString().contains(".slimdeo-")));

        var problems = deep.plan().entries().stream().filter(entry -> !entry.ready())
                .collect(Collectors.toMap(Entry::source, entry -> entry.problem().orElseThrow()));
        assertEquals(Map.of(unsupported, Problem.SOURCE_PROFILE_UNQUALIFIED, broken, Problem.SOURCE_CONTENT_UNREADABLE,
                inconclusive, Problem.SOURCE_CONTENT_UNCONFIRMED, misleading, Problem.SOURCE_CONTENT_UNREADABLE,
                cover, Problem.SOURCE_NO_VIDEO), problems);
        assertTrue(deep.plan().entries().stream().filter(entry -> !entry.ready()).noneMatch(AnalyzeAv1Batch::canAnalyze));

        var saved = StoredBatch.start(deep.plan(), 95, AudioMode.AUTO, VideoTreatment.PRESERVE);
        var store = new LocalBatchStore(root.resolve("state"));
        try (var locked = store.open()) {
            locked.replace(saved);
        }
        try (var locked = store.open()) {
            var restored = locked.load().orElseThrow();
            assertEquals(deep.plan(), restored.plan());
            assertEquals(ready, restored.executionOrder().stream().map(restored.plan().entries()::get)
                    .map(Entry::source).collect(Collectors.toSet()));
        }
    }

    @Test
    void reportsDownloadRequiredWithoutLaunchingAProbeOrTreatingAnUnknownFileAsVideo() throws Exception {
        var expected = file("scan/known.mp4");
        file("scan/unknown.dat");
        var content = new PlanAv1Batch(new LocalBatchFiles(), path -> new Observation(Result.SOURCE_DOWNLOAD_REQUIRED, false));
        var result = content.plan(folderRequest().withContentSearch(true), ignored -> { });

        assertEquals(0, result.discovery().probesStarted());
        assertFalse(result.discovery().unavailable());
        assertFalse(result.discovery().limited());
        assertEquals(List.of(expected), result.plan().entries().stream().map(Entry::source).toList());
        var entry = result.plan().entries().getFirst();
        assertEquals(Problem.SOURCE_DOWNLOAD_REQUIRED, entry.problem().orElseThrow());
        assertFalse(AnalyzeAv1Batch.canAnalyze(entry));
        assertFalse(entry.ready());
    }

    @Test
    void limitsNativeProbesAndRetainsSafePreviewsForStandardNames() throws Exception {
        for (int index = 0; index < ContentSearch.MAX_PROCESSES + 2; index++) {
            file("scan/unknown-" + index + ".dat");
        }
        var standard = file("scan/standard.mkv");
        var calls = new AtomicInteger();
        var planner = new PlanAv1Batch(new LocalBatchFiles(), path -> {
            calls.incrementAndGet();
            return new Observation(Result.VIDEO, true);
        });
        var request = folderRequest().withContentSearch(true);
        var result = planner.plan(request, ignored -> { });

        assertEquals(ContentSearch.MAX_PROCESSES, result.discovery().probesStarted());
        assertTrue(result.discovery().limited());
        assertTrue(result.plan().entries().stream().anyMatch(entry -> entry.source().equals(standard) && entry.ready()));
        assertTrue(result.plan().readyCount() >= ContentSearch.MAX_PROCESSES);
        assertTrue(result.plan().readyCount() <= ContentSearch.MAX_PROCESSES + 1);
        var reused = planner.plan(request, Optional.of(result.inventory()), ignored -> { });
        assertEquals(result, reused);
        assertEquals(ContentSearch.MAX_PROCESSES, calls.get());
    }

    @Test
    void keepsOrdinaryRowsWhenFfprobeIsUnavailable() throws Exception {
        var standard = file("scan/standard.wmv");
        file("scan/unknown.dat");
        var calls = new AtomicInteger();
        var planner = new PlanAv1Batch(new LocalBatchFiles(), path -> {
            calls.incrementAndGet();
            return new Observation(Result.UNAVAILABLE, false);
        });
        var request = folderRequest().withContentSearch(true);
        var result = planner.plan(request, ignored -> { });

        assertEquals(List.of(standard), result.plan().entries().stream().map(Entry::source).toList());
        assertEquals(1, calls.get());
        assertEquals(0, result.discovery().probesStarted());
        assertTrue(result.discovery().unavailable());
        assertEquals(result, planner.plan(request, Optional.of(result.inventory()), ignored -> { }));
        assertEquals(1, calls.get());
        assertTrue(planner.plan(request, ignored -> { }).discovery().unavailable());
        assertEquals(2, calls.get());
    }

    @Test
    void interruptionDuringAProbeCancelsBeforeFurtherFiles() throws Exception {
        file("scan/first.dat");
        file("scan/second.dat");
        var calls = new AtomicInteger();
        var planner = new PlanAv1Batch(new LocalBatchFiles(), path -> {
            calls.incrementAndGet();
            throw new InterruptedException("Stop during recognition");
        });

        assertThrows(InterruptedException.class,
                () -> planner.plan(folderRequest().withContentSearch(true), ignored -> { }));
        assertEquals(1, calls.get());
        assertFalse(Thread.currentThread().isInterrupted());
    }

    private BatchRequest folderRequest() {
        return new BatchRequest(List.of(), List.of(new Folder(root, true)), Optional.empty(), false, "-av1");
    }

    private Path file(String relativePath) throws IOException {
        Path path = root.resolve(relativePath);
        Files.createDirectories(path.getParent());
        return Files.writeString(path, relativePath);
    }
}
