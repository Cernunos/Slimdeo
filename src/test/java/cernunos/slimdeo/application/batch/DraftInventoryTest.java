// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import cernunos.slimdeo.application.batch.BatchRequest.Folder;
import cernunos.slimdeo.application.batch.BatchRequest.InputOccurrence;
import cernunos.slimdeo.application.batch.BatchRequest.RowOptions;
import cernunos.slimdeo.application.batch.PlanAv1Batch.ImportResult;
import cernunos.slimdeo.application.batch.VideoContentProbe.Observation;
import cernunos.slimdeo.application.batch.VideoContentProbe.Result;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class DraftInventoryTest {
    @TempDir
    Path root;

    @Test
    void recalculatesSevenSettingsWithoutWalkingOrProbingAgain() throws Exception {
        Path first = media("collection/02/Été en famille.data");
        Path second = media("collection/03/Archive sans extension");
        Path unsupported = media("collection/04/ancien.avi");
        Path output = Files.createDirectory(root.resolve("sortie commune"));
        var probes = new ArrayList<Path>();
        var planner = new PlanAv1Batch(new LocalBatchFiles(), path -> {
            probes.add(path);
            return new Observation(path.equals(unsupported) ? Result.UNQUALIFIED : Result.VIDEO, true);
        });
        var request = new BatchRequest(List.of(), List.of(new Folder(root.resolve("collection"), true)),
                Optional.of(output), true, "-av1").withContentSearch(true);
        var initial = planner.plan(request, ignored -> { });
        var recipe = new BatchRecipe(99, AudioMode.FLAC, new VideoTreatment(Optional.of(
                new VideoTreatment.Lut(root.resolve("plage.cube"), "0".repeat(64)))));
        var named = Optional.of("{nom}-{cible}-{index}");
        var selected = Map.of(second, new RowOptions(Optional.of(97), Optional.of(AudioMode.PCM),
                Optional.of(VideoTreatment.PRESERVE), Optional.empty(), Optional.empty(), Optional.of("archive-{index}")));
        Path occupied = Files.createDirectories(output.resolve("02")).resolve("Été en famille-99-1.mkv");
        Files.writeString(occupied, "publication existante");

        var edits = List.of(
                edit(request, "-compact", Optional.empty(), request.defaultRecipe(), Map.of()),
                edit(request, "-compact", named, request.defaultRecipe(), Map.of()),
                edit(request, "-compact", named, new BatchRecipe(99, AudioMode.COPY, VideoTreatment.PRESERVE), Map.of()),
                edit(request, "-compact", named, new BatchRecipe(99, AudioMode.FLAC, VideoTreatment.PRESERVE), Map.of()),
                edit(request, "-compact", named, recipe, Map.of()),
                edit(request, "-compact", named, recipe, Map.of(second, new RowOptions(recipe, Optional.empty(), Optional.of("-choix")))),
                edit(request, "-compact", named, recipe, selected));
        var previous = initial;
        for (var settings : edits) {
            previous = replan(planner, settings, previous);
            assertSame(initial.inventory(), previous.inventory());
            assertEquals(initial.discovery(), previous.discovery());
            assertEquals(List.of(first, second, unsupported), sources(previous));
            assertEquals(initial.plan().entries().stream().map(Entry::sourceIdentity).toList(),
                    previous.plan().entries().stream().map(Entry::sourceIdentity).toList());
            assertEquals(Optional.of(Problem.SOURCE_PROFILE_UNQUALIFIED), previous.plan().entries().get(2).problem());
        }
        assertEquals(Set.of(first, second, unsupported), Set.copyOf(probes));
        assertEquals(3, probes.size());
        assertEquals(Optional.of(Problem.DESTINATION_EXISTS), previous.plan().entries().getFirst().problem());
        assertEquals(Optional.of(occupied), previous.plan().entries().getFirst().destination());
        var secondRow = previous.plan().entries().get(1);
        assertEquals(Optional.of(output.resolve("03/archive-2.mkv")), secondRow.destination());
        assertEquals(new BatchRecipe(97, AudioMode.PCM, VideoTreatment.PRESERVE), secondRow.recipeOr(recipe));
        assertEquals("publication existante", Files.readString(occupied));
    }

    @Test
    void comparesEffectiveExclusionsForEachImportedFolder() throws Exception {
        Path keep = media("collection/source.mp4");
        Path first = media("collection/sortie A/intérieur.mp4");
        Path second = media("collection/sortie B/intérieur.mp4");
        Path staging = media("collection/.slimdeo-en-cours/cache/intérieur.mp4").getParent();
        Path outerA = Files.createDirectory(root.resolve("hors collection A"));
        Path outerB = Files.createDirectory(root.resolve("hors collection B"));
        Path library = keep.getParent();
        var planner = new PlanAv1Batch(new LocalBatchFiles());
        var recursive = List.of(new Folder(library, true));
        var initial = planner.plan(request(recursive, outerA), ignored -> { });
        assertEquals(Set.of(keep, first, second), Set.copyOf(sources(initial)));
        assertSame(initial.inventory(), replan(planner, request(recursive, outerB), initial).inventory());
        assertSame(initial.inventory(), replan(planner, request(recursive, library), initial).inventory());
        assertSame(initial.inventory(), replan(planner, request(recursive, staging), initial).inventory());

        var scoped = planner.plan(request(recursive, first.getParent()), Optional.of(initial.inventory()), ignored -> { });
        assertNotSame(initial.inventory(), scoped.inventory());
        assertEquals(Set.of(keep, second), Set.copyOf(sources(scoped)));
        var shifted = planner.plan(request(recursive, second.getParent()), Optional.of(scoped.inventory()), ignored -> { });
        assertNotSame(scoped.inventory(), shifted.inventory());
        assertEquals(Set.of(keep, first), Set.copyOf(sources(shifted)));

        var nestedImports = List.of(new Folder(library, true), new Folder(first.getParent(), true));
        var nested = planner.plan(request(nestedImports, first.getParent()), ignored -> { });
        assertEquals(List.of(second, keep, first), sources(nested));

        var shallow = List.of(new Folder(library, false));
        var topLevel = planner.plan(request(shallow, first.getParent()), Optional.of(shifted.inventory()), ignored -> { });
        assertEquals(List.of(keep), sources(topLevel));
        assertSame(topLevel.inventory(), replan(planner, request(shallow, second.getParent()), topLevel).inventory());
    }

    @Test
    void anOutputDirectoryAppearingUnderImportedRootsChangesTheScope() throws Exception {
        Path video = media("collection/caméra.mp4");
        Path inner = video.getParent().resolve("sorties à venir");
        var request = request(List.of(new Folder(video.getParent(), true)), inner);
        var planner = new PlanAv1Batch(new LocalBatchFiles());
        var initial = planner.plan(request, ignored -> { });
        Files.createDirectory(inner);
        Files.writeString(inner.resolve("ancien résultat.mp4"), "ancien résultat");
        var next = planner.plan(request, Optional.of(initial.inventory()), ignored -> { });

        assertNotSame(initial.inventory(), next.inventory());
        assertEquals(List.of(video), sources(next));
        assertTrue(next.issues().stream().anyMatch(issue -> issue.path().equals(inner)
                && issue.reason() == BatchFiles.ScanIssue.Reason.OUTPUT_DIRECTORY));
    }

    @Test
    void preservesOccurrencesAndInvalidatesSourceScopeWhenNeeded() throws Exception {
        Path first = media("collection/01/Été.mp4");
        Path second = media("collection/02/Automne sans extension");
        Path library = first.getParent().getParent();
        Path output = Files.createDirectory(root.resolve("sortie"));
        var planner = new PlanAv1Batch(new LocalBatchFiles(), path -> new Observation(Result.VIDEO, true));
        var folders = List.of(new Folder(library, true));
        var request = new BatchRequest(List.of(first), folders, Optional.of(output), true, "-av1")
                .withContentSearch(true);
        var initial = planner.plan(request, ignored -> { });
        assertEquals(List.of(first, first, second), sources(initial));
        assertEquals(Optional.of(Problem.DUPLICATE_SOURCE), initial.plan().entries().get(1).problem());

        var withoutFirstOccurrence = new BatchRequest(request.files(), folders, Optional.of(output), true, "-av1",
                Set.of(), Optional.empty(), request.defaultRecipe(), Set.of(new InputOccurrence(first, 1)), Map.of(), true);
        var occurrence = replan(planner, withoutFirstOccurrence, initial);
        assertSame(initial.inventory(), occurrence.inventory());
        assertEquals(List.of(first, second), sources(occurrence));
        assertEquals(Optional.of(output.resolve("01/Été-av1.mkv")), occurrence.plan().entries().getFirst().destination());

        var withoutFirst = new BatchRequest(request.files(), folders, Optional.of(output), true, "-av1", Set.of(first))
                .withContentSearch(true);
        var removed = planner.plan(withoutFirst, Optional.of(occurrence.inventory()), ignored -> { });
        assertNotSame(occurrence.inventory(), removed.inventory());
        assertEquals(List.of(second), sources(removed));
        var fast = planner.plan(withoutFirst.withContentSearch(false), Optional.of(removed.inventory()), ignored -> { });
        assertNotSame(removed.inventory(), fast.inventory());
        assertTrue(fast.plan().entries().isEmpty());
        var newSelection = new BatchRequest(List.of(second), folders, Optional.of(output), true, "-av1");
        assertEquals(List.of(second, first), sources(planner.plan(newSelection, Optional.of(fast.inventory()), ignored -> { })));
    }

    @Test
    void replacementRemainsBlockedUntilExplicitRefreshAndNewDiscovery() throws Exception {
        Path source = media("collection/a.data");
        Path deleted = media("collection/b.mp4");
        Path renamed = media("collection/c.wmv");
        var calls = new AtomicInteger();
        var planner = new PlanAv1Batch(new LocalBatchFiles(), path -> {
            calls.incrementAndGet();
            return new Observation(Result.VIDEO, true);
        });
        var request = new BatchRequest(List.of(), List.of(new Folder(source.getParent(), true)),
                Optional.empty(), false, "-av1").withContentSearch(true);
        var initial = planner.plan(request, ignored -> { });
        var originalIdentity = initial.plan().entries().getFirst().sourceIdentity();
        Path replacement = Files.writeString(root.resolve("remplacement"), "un média de taille différente");
        Files.move(replacement, source, StandardCopyOption.REPLACE_EXISTING);
        Files.delete(deleted);
        Path newName = Files.move(renamed, renamed.resolveSibling("d.wmv"));
        Path added = media("collection/e.avi");

        var cached = replan(planner, edit(request, "-cache", Optional.empty(), request.defaultRecipe(), Map.of()), initial);
        assertEquals(List.of(source, deleted, renamed), sources(cached));
        assertEquals(originalIdentity, cached.plan().entries().getFirst().sourceIdentity());
        assertTrue(cached.plan().entries().stream().allMatch(row -> row.problem().orElseThrow() == Problem.SOURCE_CHANGED));
        assertFalse(cached.discovery().limited());
        assertEquals(3, calls.get());

        var refreshed = planner.plan(request, ignored -> { });
        assertNotSame(cached.inventory(), refreshed.inventory());
        assertEquals(List.of(source, newName, added), sources(refreshed));
        assertEquals(3, refreshed.plan().readyCount());
        assertEquals(6, calls.get());
        assertFalse(originalIdentity.equals(refreshed.plan().entries().getFirst().sourceIdentity()));
    }

    @Test
    void interruptionCannotMutateThePreviousCompletedInventory() throws Exception {
        Path source = media("collection/initiale.mp4");
        var request = new BatchRequest(List.of(), List.of(new Folder(source.getParent(), true)),
                Optional.empty(), false, "-av1");
        var planner = new PlanAv1Batch(new LocalBatchFiles());
        var initial = planner.plan(request, ignored -> { });
        Path extra = media("collection/découverte suivante.mp4");
        assertThrows(InterruptedException.class,
                () -> planner.plan(request, progress -> Thread.currentThread().interrupt()));

        assertEquals(List.of(source), sources(replan(planner, request, initial)));
        assertEquals(Set.of(source, extra), Set.copyOf(sources(planner.plan(request, ignored -> { }))));
    }

    private static ImportResult replan(PlanAv1Batch planner, BatchRequest request, ImportResult previous)
            throws InterruptedException {
        return planner.plan(request, Optional.of(previous.inventory()), progress -> fail("Unexpected folder traversal"));
    }

    private static BatchRequest edit(BatchRequest request, String suffix, Optional<String> template,
                                     BatchRecipe recipe, Map<Path, RowOptions> overrides) {
        return new BatchRequest(request.files(), request.folders(), request.outputDirectory(), request.preserveStructure(),
                suffix, request.excludedSources(), template, recipe, request.excludedOccurrences(), overrides,
                request.contentSearch());
    }

    private static BatchRequest request(List<Folder> folders, Path output) {
        return new BatchRequest(List.of(), folders, Optional.of(output), true, "-av1");
    }

    private static List<Path> sources(ImportResult result) {
        return result.plan().entries().stream().map(Entry::source).toList();
    }

    private Path media(String name) throws Exception {
        Path source = root.resolve(name);
        Files.createDirectories(source.getParent());
        return Files.writeString(source, name);
    }
}
