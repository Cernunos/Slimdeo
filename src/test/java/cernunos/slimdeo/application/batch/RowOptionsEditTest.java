// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.batch.BatchRequest.RowOptions;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;

import static cernunos.slimdeo.application.batch.RowOptionsEdit.FieldEdit.inherit;
import static cernunos.slimdeo.application.batch.RowOptionsEdit.FieldEdit.keep;
import static cernunos.slimdeo.application.batch.RowOptionsEdit.FieldEdit.set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RowOptionsEditTest {
    @TempDir
    Path root;

    @Test
    void changingOnlyTheSuffixOfAMixedSelectionPreservesEveryOtherChoice() throws Exception {
        var a = Files.writeString(root.resolve("A.mp4"), "A");
        var b = Files.writeString(root.resolve("B.mp4"), "B");
        var c = Files.writeString(root.resolve("C.mp4"), "C");
        var firstFolder = Files.createDirectory(root.resolve("first"));
        var secondFolder = Files.createDirectory(root.resolve("second"));
        var lut = new VideoTreatment(Optional.of(new VideoTreatment.Lut(root.resolve("look.cube"), "a".repeat(64))));
        var first = new BatchRecipe(99, AudioMode.FLAC, lut);
        var second = new BatchRecipe(95, AudioMode.PCM, VideoTreatment.PRESERVE);
        var untouched = new RowOptions(second, Optional.empty(), Optional.of("-original"));
        var options = new HashMap<>(Map.of(a, new RowOptions(first, Optional.of(firstFolder), Optional.empty()),
                b, new RowOptions(second, Optional.of(secondFolder), Optional.empty()), c, untouched));
        var suffix = new RowOptionsEdit(keep(), keep(), keep(), keep(), set("-compact"));

        assertTrue(suffix.applyTo(options, List.of(b, a)));
        assertFalse(suffix.applyTo(options, List.of(b, a)));
        assertEquals(untouched, options.get(c));
        var defaults = new BatchRecipe(97, AudioMode.AUTO, VideoTreatment.PRESERVE);
        var plan = preview(List.of(a, b, c), defaults, options);
        assertEquals(List.of(first, second, second), plan.entries().stream().map(row -> row.recipeOr(defaults)).toList());
        assertEquals(List.of(firstFolder.resolve("A-compact.mkv"), secondFolder.resolve("B-compact.mkv"),
                        c.toRealPath().resolveSibling("C-original.mkv")),
                plan.entries().stream().map(row -> row.destination().orElseThrow()).toList());

        assertTrue(new RowOptionsEdit(keep(), inherit(), keep(), keep(), keep()).applyTo(options, List.of(a)));
        var changed = new BatchRecipe(97, AudioMode.COPY, VideoTreatment.PRESERVE);
        var revised = preview(List.of(a, b, c), changed, options);
        assertEquals(new BatchRecipe(99, AudioMode.COPY, lut), revised.entries().getFirst().recipeOr(changed));
        assertEquals(second, revised.entries().get(1).recipeOr(changed));
        assertEquals(first, plan.entries().getFirst().recipeOr(defaults));
    }

    @Test
    void defaultEditKeepsInheritanceAndExplicitValueCanBeResetIndependently() {
        var source = root.resolve("video.mp4");
        var options = new HashMap<Path, RowOptions>();
        assertFalse(new RowOptionsEdit(keep(), keep(), keep(), keep(), keep()).applyTo(options, List.of(source)));
        assertTrue(options.isEmpty());

        assertTrue(new RowOptionsEdit(set(95), keep(), keep(), keep(), keep()).applyTo(options, List.of(source)));
        assertEquals(Optional.of(95), options.get(source).targetVmaf());
        assertTrue(new RowOptionsEdit(inherit(), keep(), keep(), keep(), keep()).applyTo(options, List.of(source)));
        assertTrue(options.isEmpty());
    }

    @Test
    void settingASelectionNameTemplateReplacesItsSuffixAndCanBeReversed() {
        var source = root.resolve("vidéo.mp4");
        var untouched = root.resolve("autre.mp4");
        var options = new HashMap<>(Map.of(source, new RowOptions(Optional.of(99), Optional.empty(),
                Optional.empty(), Optional.of(root), Optional.of("-previous")), untouched,
                new RowOptions(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.of("-untouched"))));
        var template = new RowOptionsEdit(keep(), keep(), keep(), keep(), keep(), set("{nom}-{cible}-{index}"));

        assertTrue(template.applyTo(options, List.of(source)));
        assertFalse(template.applyTo(options, List.of(source)));
        assertEquals(Optional.empty(), options.get(source).suffix());
        assertEquals(Optional.of("{nom}-{cible}-{index}"), options.get(source).nameTemplate());
        assertEquals(Optional.of(99), options.get(source).targetVmaf());
        assertEquals(Optional.of(root), options.get(source).outputDirectory());
        assertEquals(Optional.of("-untouched"), options.get(untouched).suffix());

        assertTrue(new RowOptionsEdit(keep(), keep(), keep(), keep(), set("-new")).applyTo(options, List.of(source)));
        assertEquals(Optional.of("-new"), options.get(source).suffix());
        assertEquals(Optional.empty(), options.get(source).nameTemplate());

        assertTrue(template.applyTo(options, List.of(source)));
        assertTrue(new RowOptionsEdit(keep(), keep(), keep(), keep(), inherit(), inherit())
                .applyTo(options, List.of(source)));
        assertEquals(Optional.empty(), options.get(source).suffix());
        assertEquals(Optional.empty(), options.get(source).nameTemplate());
        assertEquals(Optional.of(99), options.get(source).targetVmaf());
    }

    @Test
    void aRowCannotSpecifyBothNamingModes() {
        assertThrows(IllegalArgumentException.class, () -> new RowOptions(Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.of("-new"), Optional.of("{nom}-{cible}")));
        assertThrows(IllegalArgumentException.class, () -> new RowOptionsEdit(keep(), keep(), keep(), keep(),
                set("-new"), set("{nom}-{cible}")));
    }

    @Test
    void resettingFolderAndSuffixRestoresTheBatchTemplateAndReportsAnExistingOutput() throws Exception {
        var source = Files.writeString(root.resolve("video.mp4"), "source");
        var alternate = Files.createDirectory(root.resolve("other"));
        var shared = Files.createDirectory(root.resolve("shared"));
        var occupied = Files.writeString(shared.resolve("video-97.mkv"), "already there");
        var options = new HashMap<>(Map.of(source, new RowOptions(Optional.of(97), Optional.empty(),
                Optional.empty(), Optional.of(alternate), Optional.of("-other"))));

        assertTrue(new RowOptionsEdit(keep(), keep(), keep(), inherit(), inherit()).applyTo(options, List.of(source)));
        var defaults = new BatchRecipe(99, AudioMode.FLAC, VideoTreatment.PRESERVE);
        var plan = new PlanAv1Batch(new LocalBatchFiles()).plan(new BatchRequest(List.of(source), List.of(),
                Optional.of(shared), false, "-av1", Set.of(), Optional.of("{nom}-{cible}"), defaults, Set.of(), options));
        var entry = plan.entries().getFirst();
        assertEquals(97, entry.recipeOr(defaults).targetVmaf());
        assertEquals(Optional.of(occupied), entry.destination());
        assertEquals(Optional.of(BatchPlan.Problem.DESTINATION_EXISTS), entry.problem());
        assertEquals("already there", Files.readString(occupied));
        assertEquals("source", Files.readString(source));
    }

    private BatchPlan preview(List<Path> sources, BatchRecipe defaults, Map<Path, RowOptions> options) throws Exception {
        return new PlanAv1Batch(new LocalBatchFiles()).plan(new BatchRequest(sources, List.of(), Optional.empty(),
                false, "-av1", Set.of(), Optional.empty(), defaults, Set.of(), options));
    }
}
