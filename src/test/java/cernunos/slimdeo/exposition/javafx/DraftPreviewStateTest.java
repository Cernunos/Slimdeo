// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.BatchRequest.Folder;
import cernunos.slimdeo.application.batch.BatchWorkspaceReport;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.batch.PlanAv1Batch.ImportResult;
import cernunos.slimdeo.application.batch.VideoContentProbe.Observation;
import cernunos.slimdeo.application.batch.VideoContentProbe.Result;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.exposition.javafx.DraftPreviewState.AnalysisOutcome;
import cernunos.slimdeo.exposition.javafx.DraftPreviewState.Discovery;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class DraftPreviewStateTest {
    @TempDir
    Path root;

    private final DraftPreviewState state = new DraftPreviewState();
    private final PlanAv1Batch planner = new PlanAv1Batch(new LocalBatchFiles());

    @Test
    void onlyTheLastDebouncedEditCanStartEvenWhenTheRequestReturnsToItsPreviousValue() throws Exception {
        Path source = media("collection/Été.mp4");
        var original = request(source.getParent(), "-av1", 95);
        var first = state.request(original, false);
        var intermediate = state.request(request(source.getParent(), "-compact", 95), false);
        var last = state.request(original, false);

        assertEquals(first.request(), last.request());
        assertNotSame(first, last);
        assertFalse(state.start(first));
        assertFalse(state.start(intermediate));
        assertNoPreview();
        assertTrue(state.start(last));
        assertFalse(state.start(last));
        assertTrue(state.isDiscovering(last));
        var result = plan(planner, last);
        assertTrue(state.complete(last, result));
        assertFalse(state.isDiscovering(last));
        assertFalse(state.complete(last, result));
        assertSame(result, state.current().orElseThrow());
    }

    @Test
    void aReplacedCollectionCannotReportProgressOrOverwriteTheNextPreview() throws Exception {
        Path firstSource = media("Été/initial.mp4");
        Path secondSource = media("Août/récent.mp4");
        var first = state.request(request(firstSource.getParent(), "-av1", 95), true);
        assertTrue(state.start(first));
        var firstResult = plan(planner, first);

        var second = state.request(request(secondSource.getParent(), "-av1", 95), true);
        assertFalse(state.isDiscovering(first));
        assertNoPreview();
        assertTrue(state.start(second));
        assertFalse(state.complete(first, firstResult));
        assertTrue(state.isDiscovering(second));
        var secondResult = plan(planner, second);
        assertTrue(state.complete(second, secondResult));
        assertFalse(state.fail(first));
        assertFalse(state.complete(first, firstResult));
        assertSame(secondResult, state.current().orElseThrow());
        assertEquals(List.of(secondSource), sources(secondResult));
        assertSame(secondResult.inventory(), state.request(second.request(), false).inventory().orElseThrow());
    }

    @Test
    void discardingAnEditBeforeOrAfterItStartsInvalidatesItsTicketAndClearsTheInventory() throws Exception {
        Path source = media("collection/annulation.mp4");
        var request = request(source.getParent(), "-av1", 95);
        var initial = show(request);

        var waiting = state.request(request, false);
        assertSame(initial.inventory(), waiting.inventory().orElseThrow());
        state.discard();
        assertFalse(state.start(waiting));
        assertNoPreview();

        var running = state.request(request, false);
        assertTrue(running.inventory().isEmpty());
        assertTrue(state.start(running));
        var lateResult = plan(planner, running);
        state.discard();
        assertFalse(state.isDiscovering(running));
        assertFalse(state.complete(running, lateResult));
        assertFalse(state.fail(running));
        assertNoPreview();
        assertTrue(state.request(request, false).inventory().isEmpty());
    }

    @Test
    void aFailedEditLeavesOnlyTheLastValidInventoryForRetry() throws Exception {
        Path source = media("collection/source.mp4");
        var initial = show(request(source.getParent(), "-av1", 95));
        var edited = request(source.getParent(), "-compact", 95);
        var failed = state.request(edited, false);
        assertTrue(state.start(failed));
        assertTrue(state.fail(failed));
        assertFalse(state.isDiscovering(failed));
        assertNoPreview();

        var retry = state.request(edited, false);
        assertSame(initial.inventory(), retry.inventory().orElseThrow());
        assertTrue(state.start(retry));
        var result = planner.plan(retry.request(), retry.inventory(), progress -> fail("Unexpected folder traversal"));
        assertTrue(state.complete(retry, result));
        assertEquals(Optional.of(source.toRealPath().resolveSibling("source-compact.mkv")),
                result.plan().entries().getFirst().destination());
    }

    @Test
    void aRefreshClearsDiscoveryEvenWhenAnEditReplacesItBeforeItStarts() throws Exception {
        Path initial = media("collection/01.mp4");
        var request = request(initial.getParent(), "-av1", 95);
        var old = show(request);
        Path added = media("collection/02.mp4");
        var refresh = state.request(request, true);
        var edit = state.request(request(initial.getParent(), "-compact", 95), false);

        assertFalse(state.start(refresh));
        assertTrue(refresh.inventory().isEmpty());
        assertTrue(edit.inventory().isEmpty());
        assertNoPreview();
        assertTrue(state.start(edit));
        var latest = plan(planner, edit);
        assertNotSame(old.inventory(), latest.inventory());
        assertEquals(List.of(initial, added), sources(latest));
        assertTrue(state.complete(edit, latest));
        assertTrue(state.canApprove());
    }

    @Test
    void theProbeBudgetCanLeaveAnApprovablePartialPreview() throws Exception {
        Path source = media("collection/visible.mp4");
        for (int index = 0; index < 257; index++) {
            Files.writeString(source.getParent().resolve("note-" + index + ".txt"), "annexe");
        }
        var searching = new PlanAv1Batch(new LocalBatchFiles(), path ->
                new Observation(path.equals(source) ? Result.VIDEO : Result.NOT_VIDEO, true));
        var discovery = state.request(request(source.getParent(), "-av1", 95).withContentSearch(true), true);
        assertTrue(state.start(discovery));
        var partial = plan(searching, discovery);

        assertTrue(partial.discovery().limited());
        assertEquals(256, partial.discovery().probesStarted());
        assertEquals(List.of(source), sources(partial));
        assertEquals(1, partial.plan().readyCount());
        assertTrue(state.complete(discovery, partial));
        assertTrue(state.canApprove());
        assertSame(partial, state.approve().orElseThrow());
        assertNoPreview();
    }

    @Test
    void anAnalysisOfThePreviousRecipeCannotFinishOrReportProgressForTheNewRecipe() throws Exception {
        Path source = media("collection/source.mp4");
        assertTrue(state.beginAnalysis().isEmpty());
        var before = show(request(source.getParent(), "-av1", 95));
        assertTrue(state.canApprove());
        var original = state.beginAnalysis().orElseThrow();
        assertSame(before, original.preview());
        assertTrue(state.isAnalyzing(original));
        assertFalse(state.canApprove());
        assertTrue(state.beginAnalysis().isEmpty());

        var edited = state.request(request(source.getParent(), "-av1", 99), false);
        assertFalse(state.isAnalyzing(original));
        assertFalse(state.cancelAnalysis());
        assertNoPreview();
        assertTrue(state.start(edited));
        var after = plan(planner, edited);
        assertSame(before.inventory(), after.inventory());
        assertEquals(99, after.defaultRecipe().targetVmaf());
        assertTrue(state.complete(edited, after));
        var current = state.beginAnalysis().orElseThrow();
        var emptyReport = Optional.of(new BatchWorkspaceReport(List.of(), 0));
        assertEquals(AnalysisOutcome.OBSOLETE, state.finishAnalysis(original, emptyReport));
        assertTrue(state.workspaceReport().isEmpty());
        assertTrue(state.isAnalyzing(current));
        assertFalse(state.canApprove());
        assertEquals(AnalysisOutcome.CURRENT, state.finishAnalysis(current, emptyReport));
        assertEquals(emptyReport, state.workspaceReport());
        assertSame(after, state.current().orElseThrow());
        assertTrue(state.canApprove());

        assertTrue(state.beginAnalysis().isPresent());
        assertTrue(state.workspaceReport().isEmpty());
    }

    @Test
    void aLateSuccessAfterCancellingAnalysisCannotBeShownAndApprovalCanBeConsumedOnce() throws Exception {
        Path source = media("collection/source.mp4");
        var preview = show(request(source.getParent(), "-av1", 95));
        var analysis = state.beginAnalysis().orElseThrow();
        assertTrue(state.cancelAnalysis());
        assertFalse(state.cancelAnalysis());

        assertFalse(state.isAnalyzing(analysis));
        assertTrue(state.beginAnalysis().isEmpty());
        assertTrue(state.approve().isEmpty());
        var emptyReport = Optional.of(new BatchWorkspaceReport(List.of(), 0));
        assertEquals(AnalysisOutcome.CANCELLED, state.finishAnalysis(analysis, emptyReport));
        assertEquals(AnalysisOutcome.OBSOLETE, state.finishAnalysis(analysis, emptyReport));
        assertTrue(state.workspaceReport().isEmpty());
        assertFalse(state.cancelAnalysis());
        assertSame(preview, state.current().orElseThrow());
        assertTrue(state.canApprove());
        assertSame(preview, state.approve().orElseThrow());
        assertNoPreview();
    }

    @Test
    void aReplacementAtTheSamePathRequiresFreshDiscoveryBeforeApproval() throws Exception {
        Path source = media("collection/source sans extension");
        var probes = new ArrayList<Path>();
        var searching = new PlanAv1Batch(new LocalBatchFiles(), path -> {
            probes.add(path);
            return new Observation(Result.VIDEO, true);
        });
        var settings = request(source.getParent(), "-av1", 95).withContentSearch(true);
        var initial = state.request(settings, false);
        assertTrue(state.start(initial));
        var before = plan(searching, initial);
        assertTrue(state.complete(initial, before));
        assertTrue(state.canApprove());
        Path replacement = Files.writeString(root.resolve("remplacement"), "Remplacement de taille différente");
        Files.move(replacement, source, StandardCopyOption.REPLACE_EXISTING);

        var edited = state.request(request(source.getParent(), "-compact", 95).withContentSearch(true), false);
        assertTrue(state.start(edited));
        var outdated = searching.plan(edited.request(), edited.inventory(), progress -> fail("Unexpected folder traversal"));
        assertSame(before.inventory(), outdated.inventory());
        assertEquals(List.of(source), probes);
        assertFalse(outdated.discovery().limited());
        assertEquals(Optional.of(Problem.SOURCE_CHANGED), outdated.plan().entries().getFirst().problem());
        assertTrue(state.complete(edited, outdated));
        assertSame(outdated, state.current().orElseThrow());
        assertFalse(state.canApprove());
        assertTrue(state.approve().isEmpty());

        var refresh = state.request(edited.request(), true);
        assertTrue(state.start(refresh));
        var refreshed = plan(searching, refresh);
        assertNotSame(before.inventory(), refreshed.inventory());
        assertEquals(List.of(source, source), probes);
        assertTrue(state.complete(refresh, refreshed));
        assertTrue(state.canApprove());
    }

    private void assertNoPreview() {
        assertTrue(state.current().isEmpty());
        assertFalse(state.canApprove());
        assertFalse(state.canAnalyze());
        assertTrue(state.approve().isEmpty());
    }

    private ImportResult show(BatchRequest request) throws InterruptedException {
        var ticket = state.request(request, false);
        assertTrue(state.start(ticket));
        var result = plan(planner, ticket);
        assertTrue(state.complete(ticket, result));
        return result;
    }

    private static ImportResult plan(PlanAv1Batch planner, Discovery ticket) throws InterruptedException {
        return planner.plan(ticket.request(), ticket.inventory(), ignored -> {});
    }

    private static BatchRequest request(Path folder, String suffix, int target) {
        return new BatchRequest(List.of(), List.of(new Folder(folder, true)), Optional.empty(), false, suffix,
                Set.of(), Optional.empty(), target);
    }

    private Path media(String relative) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, "Vidéo synthétique");
    }

    private static List<Path> sources(ImportResult preview) {
        return preview.plan().entries().stream().map(Entry::source).toList();
    }
}
