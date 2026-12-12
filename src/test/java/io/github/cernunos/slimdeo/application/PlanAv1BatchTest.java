// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import io.github.cernunos.slimdeo.application.BatchFiles.ScanIssue;
import io.github.cernunos.slimdeo.application.BatchFiles.ScanProgress;
import io.github.cernunos.slimdeo.application.BatchPlan.Entry;
import io.github.cernunos.slimdeo.application.BatchPlan.Problem;
import io.github.cernunos.slimdeo.application.BatchRequest.Folder;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchFiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlanAv1BatchTest {
    @TempDir
    Path files;

    private final PlanAv1Batch planner = new PlanAv1Batch(new LocalBatchFiles());

    @Test
    void showsTheOutputAlongsideEachSourceAndNeutralizesDuplicateImports() throws Exception {
        Path first = createFile("vacances/Les Pyrénées.mov");
        Path second = createFile("autre/Les Pyrénées.mp4");
        var plan = planner.plan(new BatchRequest(List.of(first, second, first), List.of(), Optional.empty(),
                false, BatchRequest.DEFAULT_SUFFIX));

        assertEquals(2, plan.readyCount());
        assertEquals(List.of(first.toRealPath().resolveSibling("Les Pyrénées-av1.mkv"),
                        second.toRealPath().resolveSibling("Les Pyrénées-av1.mkv")),
                plan.entries().stream().filter(Entry::ready).map(entry -> entry.destination().orElseThrow()).toList());
        assertEquals(Optional.of(Problem.DUPLICATE_SOURCE), plan.entries().getLast().problem());
    }

    @Test
    void previewsPerVideoTargetDestinationAndSuffixWithoutWritingAnything() throws Exception {
        var first = createFile("caméra/01.mov");
        var second = createFile("caméra/02.mp4");
        var third = createFile("caméra/03.mkv");
        var defaultOutput = Files.createDirectory(files.resolve("sorties"));
        var selectedOutput = Files.createDirectory(files.resolve("extraits"));
        var recipe = new BatchRecipe(99, AudioMode.FLAC, VideoTreatment.PRESERVE);
        var options = Map.of(second, new BatchRequest.RowOptions(recipe, Optional.of(selectedOutput), Optional.empty()),
                third, new BatchRequest.RowOptions(recipe, Optional.empty(), Optional.of("-copie")));

        var plan = planner.plan(new BatchRequest(List.of(), List.of(new Folder(first.getParent(), true)),
                Optional.of(defaultOutput), false, "-av1", Set.of(), Optional.of("{nom}-{cible}-{index}"),
                95, Set.of(), options));

        assertEquals(3, plan.readyCount());
        assertEquals(List.of(defaultOutput.resolve("01-95-1.mkv"), selectedOutput.resolve("02-99-2.mkv"),
                        defaultOutput.resolve("03-copie.mkv")),
                plan.entries().stream().map(entry -> entry.destination().orElseThrow()).toList());
        assertEquals(List.of(Optional.empty(), Optional.of(recipe), Optional.of(recipe)),
                plan.entries().stream().map(Entry::recipeOverride).toList());
        assertEquals("caméra/03.mkv", Files.readString(third));
        for (var entry : plan.entries()) {
            assertFalse(Files.exists(entry.destination().orElseThrow()));
        }
    }

    @Test
    void removingAnOverlappingImportRetainsTheReadyOccurrenceAndRecalculatesIndexes() throws Exception {
        Path first = createFile("vacances/Les Pyrénées.mov");
        Path second = createFile("autre/Le lac.webm");
        var imports = List.of(new Folder(first.getParent(), false), new Folder(second.getParent(), false));
        var removed = Set.of(new BatchRequest.InputOccurrence(first, 2));
        var request = new BatchRequest(List.of(first), imports, Optional.empty(), false, "-av1", Set.of(),
                Optional.of("{index}-{nom}"), 95, removed);

        var plan = planner.plan(request);

        assertEquals(2, plan.readyCount());
        assertEquals(List.of(first, second), plan.entries().stream().map(Entry::source).toList());
        assertEquals(List.of("1-Les Pyrénées.mkv", "2-Le lac.mkv"),
                plan.entries().stream().map(entry -> entry.destination().orElseThrow().getFileName().toString()).toList());
    }

    @ParameterizedTest
    @CsvSource({"Vidéo, VIDÉO", "κόσμος, κόσμοσ"})
    void flagsDestinationCollisionsWithoutChoosingAnAutomaticWinner(String firstName, String secondName) throws Exception {
        Path first = createFile("vacances/" + firstName + ".mp4");
        Path second = createFile("autre/" + secondName + ".mov");
        Path unrelated = createFile("autre/Famille.mkv");
        Path output = Files.createDirectory(files.resolve("sortie"));
        var plan = planner.plan(new BatchRequest(List.of(first, second, unrelated), List.of(), Optional.of(output),
                false, "-réduit"));

        assertEquals(1, plan.readyCount());
        assertEquals(output.resolve(firstName + "-réduit.mkv"), plan.entries().getFirst().destination().orElseThrow());
        assertEquals(List.of(Problem.DUPLICATE_DESTINATION, Problem.DUPLICATE_DESTINATION),
                plan.entries().stream().flatMap(entry -> entry.problem().stream()).toList());
        assertFalse(Files.exists(output.resolve("Famille-réduit.mkv")));
    }

    @Test
    void retainsTheFolderStructureAndFreezesTheListAtPreviewTime() throws Exception {
        createFile("vacances/jour 1/IMG_0001.mp4");
        createFile("vacances/jour 2/IMG_0001.mp4");
        Path root = files.resolve("vacances");
        Path output = Files.createDirectory(root.resolve("sortie"));
        createFile("vacances/sortie/ancienne vidéo.mkv");

        var plan = planner.plan(new BatchRequest(List.of(), List.of(new Folder(root, true)),
                Optional.of(output), true, "-av1"));
        createFile("vacances/jour 3/nouvelle vidéo.mp4");

        assertEquals(2, plan.readyCount());
        assertEquals(List.of(output.resolve("jour 1/IMG_0001-av1.mkv"), output.resolve("jour 2/IMG_0001-av1.mkv")),
                plan.entries().stream().map(entry -> entry.destination().orElseThrow()).toList());
        assertFalse(Files.exists(output.resolve("jour 1")));
        assertFalse(Files.exists(output.resolve("jour 2")));
        assertThrows(UnsupportedOperationException.class, () -> plan.entries().clear());
    }

    @Test
    void refusesOutputPathsThatWouldNeedTheSameNameForAFileAndADirectory() throws Exception {
        createFile("vacances/film.mp4");
        createFile("vacances/film-av1.mkv/inside.mp4");
        Path output = Files.createDirectory(files.resolve("sortie"));

        var plan = planner.plan(new BatchRequest(List.of(), List.of(new Folder(files.resolve("vacances"), true)),
                Optional.of(output), true, "-av1"));

        assertEquals(0, plan.readyCount());
        assertEquals(List.of(Problem.DESTINATION_OVERLAP, Problem.DESTINATION_OVERLAP),
                plan.entries().stream().flatMap(entry -> entry.problem().stream()).toList());
    }

    @Test
    void keepsAnExistingOutputAndAllowsTheOtherRowsToRun() throws Exception {
        Path first = createFile("video.mp4");
        Path second = createFile("other.webm");
        Path existing = createFile("video-av1.mkv");
        var plan = planner.plan(new BatchRequest(List.of(first, second), List.of(), Optional.empty(), false, "-av1"));

        assertEquals(1, plan.readyCount());
        assertEquals(Optional.of(Problem.DESTINATION_EXISTS), plan.entries().getFirst().problem());
        assertEquals("video-av1.mkv", Files.readString(existing));
    }

    @Test
    void excludesARemovedFileAndRecalculatesTheConflict() throws Exception {
        Path first = createFile("vacances/film.mov");
        Path second = createFile("vacances/film.mp4");
        var plan = planner.plan(new BatchRequest(List.of(), List.of(new Folder(first.getParent(), false)),
                Optional.empty(), false, "-av1", Set.of(second)));

        assertEquals(1, plan.readyCount());
        assertEquals(first, plan.entries().getFirst().source());
    }

    @ParameterizedTest
    @ValueSource(strings = {"../out", "\\..\\out", ":other", "?folder",
            "12345678901234567890123456789012345678901"})
    void preventsSuffixesThatCouldProduceInvalidOrEscapingPaths(String suffix) throws Exception {
        Path source = createFile("vidéo.mov");
        var plan = planner.plan(new BatchRequest(List.of(source), List.of(), Optional.empty(), false, suffix));

        assertEquals(Optional.of(Problem.INVALID_SUFFIX), plan.entries().getFirst().problem());
        assertTrue(plan.entries().getFirst().destination().isEmpty());
    }

    @Test
    void expandsTokensInThePreviewAndKeepsTheFolderStructure() throws Exception {
        Path removed = createFile("vacances/jour 1/0 retrait.mov");
        createFile("vacances/jour 1/Les Pyrénées $ {codec}.mov");
        createFile("vacances/jour 2/Le lac.webm");
        Path output = Files.createDirectory(files.resolve("sortie"));
        var imports = List.of(new Folder(files.resolve("vacances"), true));
        var template = Optional.of("{index}-{nom}-{codec}-{cible}");

        var plan = planner.plan(new BatchRequest(List.of(), imports, Optional.of(output), true,
                "suffixe:inutilisé", Set.of(removed), template, 97));

        assertEquals(2, plan.readyCount());
        assertEquals(List.of(output.resolve("jour 1/1-Les Pyrénées $ {codec}-av1-97.mkv"),
                        output.resolve("jour 2/2-Le lac-av1-97.mkv")),
                plan.entries().stream().map(entry -> entry.destination().orElseThrow()).toList());
        assertFalse(Files.exists(output.resolve("jour 1")));

        var updated = planner.plan(new BatchRequest(List.of(), imports, Optional.of(output), true,
                BatchRequest.DEFAULT_SUFFIX, Set.of(removed), template, 99));
        assertEquals(output.resolve("jour 1/1-Les Pyrénées $ {codec}-av1-99.mkv"),
                updated.entries().getFirst().destination().orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "{crf}-{nom}", "{nom", "{nom}}", "{n{om}}", "../{nom}", "haut\\{nom}", "C:{nom}"})
    void refusesInvalidModelsBeforeResolvingAnOutputPath(String template) throws Exception {
        Path source = createFile("vidéo.mov");
        var plan = planner.plan(new BatchRequest(List.of(source), List.of(), Optional.empty(), false,
                BatchRequest.DEFAULT_SUFFIX, Set.of(), Optional.of(template), 95));

        assertEquals(Optional.of(Problem.INVALID_NAME_TEMPLATE), plan.entries().getFirst().problem());
        assertTrue(plan.entries().getFirst().destination().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"CON.{codec}", "COM²", ".", ".."})
    void refusesNonportableNamesProducedByAValidModel(String template) throws Exception {
        Path source = createFile("vidéo.mov");
        var plan = planner.plan(new BatchRequest(List.of(source), List.of(), Optional.empty(), false,
                BatchRequest.DEFAULT_SUFFIX, Set.of(), Optional.of(template), 95));

        assertEquals(Optional.of(Problem.INVALID_DESTINATION_NAME), plan.entries().getFirst().problem());
        assertTrue(plan.entries().getFirst().destination().isEmpty());
    }

    @Test
    void blocksBothRowsThatGenerateTheSameNameThroughATemplate() throws Exception {
        Path first = createFile("vacances/vidéo.mov");
        Path second = createFile("vacances/autre.webm");
        Path output = Files.createDirectory(files.resolve("sortie"));
        var plan = planner.plan(new BatchRequest(List.of(first, second), List.of(), Optional.of(output), false,
                BatchRequest.DEFAULT_SUFFIX, Set.of(), Optional.of("collecte-{codec}"), 95));

        assertEquals(0, plan.readyCount());
        assertEquals(List.of(Problem.DUPLICATE_DESTINATION, Problem.DUPLICATE_DESTINATION),
                plan.entries().stream().flatMap(entry -> entry.problem().stream()).toList());
        assertFalse(Files.exists(output.resolve("collecte-av1.mkv")));
    }

    @Test
    void refusesATemplateThatWouldWriteOverTheSource() throws Exception {
        Path source = createFile("original.mkv");
        var plan = planner.plan(new BatchRequest(List.of(source), List.of(), Optional.empty(), false,
                BatchRequest.DEFAULT_SUFFIX, Set.of(), Optional.of("{nom}"), 95));

        assertEquals(Optional.of(Problem.DESTINATION_EXISTS), plan.entries().getFirst().problem());
        assertEquals("original.mkv", Files.readString(source));
    }

    @Test
    void showsAFailedImportWithoutRemovingOtherRootsOrDuplicatingTheReadySource() throws Exception {
        Path missing = files.resolve("inexistant");
        Path first = createFile("premier/jour 1/vidéo.mkv");
        Path second = createFile("deuxième/vidéo.mov");
        var updates = new ArrayList<ScanProgress>();

        var result = planner.plan(new BatchRequest(List.of(first),
                List.of(new Folder(files.resolve("premier"), true), new Folder(missing, true),
                        new Folder(files.resolve("deuxième"), true)), Optional.empty(), false, "-av1"),
                updates::add);

        assertEquals(List.of(first, first, second), result.plan().entries().stream().map(Entry::source).toList());
        assertEquals(List.of(first, second),
                result.plan().entries().stream().filter(Entry::ready).map(Entry::source).toList());
        assertEquals(List.of(new ScanIssue(missing, ScanIssue.Reason.UNAVAILABLE)), result.issues());
        assertEquals(new ScanProgress(3, 2, 2), updates.getLast());
    }

    @Test
    void excludesSeparateOutputDirectoriesWithoutExcludingASourceBesideItsOutput() throws Exception {
        Path first = createFile("collection/originaux/film.mkv");
        Path second = createFile("collection/souvenirs/vidéo.mp4");
        Path sharedOutput = createFile("collection/export commun/résultat.mkv").getParent();
        Path otherOutput = createFile("collection/export perso/résultat.mkv").getParent();
        var recipe = new BatchRecipe(97, AudioMode.FLAC, VideoTreatment.PRESERVE);
        var options = Map.of(first, new BatchRequest.RowOptions(recipe, Optional.of(otherOutput), Optional.empty()),
                second, new BatchRequest.RowOptions(recipe, Optional.of(second.getParent()), Optional.empty()));

        var result = planner.plan(new BatchRequest(List.of(), List.of(new Folder(files.resolve("collection"), true)),
                Optional.of(sharedOutput), false, "-av1", Set.of(), Optional.empty(), 95, Set.of(), options),
                ignored -> {});

        assertEquals(List.of(first, second), result.plan().entries().stream().map(Entry::source).toList());
        assertEquals(Set.of(new ScanIssue(sharedOutput, ScanIssue.Reason.OUTPUT_DIRECTORY),
                new ScanIssue(otherOutput, ScanIssue.Reason.OUTPUT_DIRECTORY)), Set.copyOf(result.issues()));
        assertEquals(otherOutput.resolve("film-av1.mkv"), result.plan().entries().getFirst().destination().orElseThrow());
        assertEquals(second.getParent().resolve("vidéo-av1.mkv"),
                result.plan().entries().getLast().destination().orElseThrow());
    }

    private Path createFile(String name) throws IOException {
        Path file = files.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, name);
    }
}
