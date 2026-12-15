// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import cernunos.slimdeo.application.conversion.Av1Analysis;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.files.DestinationSpace;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.QualityTarget;

/** Estimates each distinct source in a draft without preparing or writing its destination. */
public final class AnalyzeAv1Batch {
    public record Estimate(int index, int targetVmaf, Optional<Av1Analysis> analysis, Optional<IOException> error) {
    }

    public record Report(List<Estimate> estimates, BatchWorkspaceReport workspace) {
        public Report {
            estimates = List.copyOf(estimates);
        }
    }

    interface Events {
        void rowStarted(int index);
        default void progress(int index, ConvertAv1.Progress progress) { }
        default void rowFinished() { }
        default void preparing(RunPreparation.Phase phase) { }
    }

    private final ConvertAv1 converter;
    private final BatchFiles files;
    private final DestinationSpace destinationSpace;

    public AnalyzeAv1Batch(ConvertAv1 converter, BatchFiles files) {
        this(converter, files, ignored -> Map.of());
    }

    public AnalyzeAv1Batch(ConvertAv1 converter, BatchFiles files, DestinationSpace destinationSpace) {
        this.converter = converter;
        this.files = files;
        this.destinationSpace = destinationSpace;
    }

    public static boolean canAnalyze(Entry entry) {
        return entry.sourceIdentity().isPresent() && entry.problem().filter(Problem::preventsSourceAnalysis).isEmpty();
    }

    public List<Estimate> analyze(BatchPlan plan, int vmafTarget, AudioMode audioMode, Consumer<Integer> progress)
            throws IOException, InterruptedException {
        return analyze(plan, vmafTarget, audioMode, VideoTreatment.PRESERVE, progress);
    }

    public Report analyzeWithWorkspace(BatchPlan plan, BatchRecipe recipe, Consumer<Integer> progress)
            throws IOException, InterruptedException {
        return analyzeWithWorkspace(plan, recipe, (Events) progress::accept);
    }

    public Report analyzeObserved(BatchPlan plan, BatchRecipe recipe, AnalysisObservations observations)
            throws IOException, InterruptedException {
        try (observations) {
            return analyzeWithWorkspace(plan, recipe, observations);
        }
    }

    private Report analyzeWithWorkspace(BatchPlan plan, BatchRecipe recipe, Events events)
            throws IOException, InterruptedException {
        var estimates = analyze(plan, recipe, events);
        events.preparing(RunPreparation.Phase.ANALYSIS_SPACE);
        return new Report(estimates, EstimateBatchWorkspace.estimate(plan, estimates, destinationSpace));
    }

    public List<Estimate> analyze(BatchPlan plan, int vmafTarget, AudioMode audioMode, VideoTreatment treatment,
                                  Consumer<Integer> progress) throws IOException, InterruptedException {
        return analyze(plan, new BatchRecipe(vmafTarget, audioMode, treatment), progress::accept);
    }

    private List<Estimate> analyze(BatchPlan plan, BatchRecipe defaults, Events events)
            throws IOException, InterruptedException {
        QualityTarget.forPoints(defaults.targetVmaf());
        if (plan.entries().stream().noneMatch(AnalyzeAv1Batch::canAnalyze)) {
            return List.of();
        }
        events.preparing(RunPreparation.Phase.ANALYSIS_TOOLS);
        var tools = converter.validateTools();
        var estimates = new ArrayList<Estimate>();
        for (int index = 0; index < plan.entries().size(); index++) {
            Entry entry = plan.entries().get(index);
            if (canAnalyze(entry)) {
                if (Thread.interrupted()) {
                    throw new InterruptedException("Batch analysis interrupted");
                }
                events.rowStarted(index);
                int row = index;
                estimates.add(analyze(index, entry, entry.recipeOr(defaults), tools, value -> events.progress(row, value)));
                events.rowFinished();
            }
        }
        return List.copyOf(estimates);
    }

    private Estimate analyze(int index, Entry entry, BatchRecipe recipe, EncodingToolStatus tools,
                             Consumer<ConvertAv1.Progress> progress) throws InterruptedException {
        try {
            checkSource(entry);
            var source = entry.sourceIdentity().orElseThrow();
            var analysis = converter.analyze(source.canonicalPath(), source.sizeBytes(), recipe.targetVmaf(),
                    recipe.audioMode(), recipe.videoTreatment(), tools, progress);
            checkSource(entry);
            return new Estimate(index, recipe.targetVmaf(), Optional.of(analysis), Optional.empty());
        } catch (IOException failure) {
            return new Estimate(index, recipe.targetVmaf(), Optional.empty(), Optional.of(failure));
        }
    }

    private void checkSource(Entry entry) throws IOException {
        if (!files.sourceIdentity(entry.source()).equals(entry.sourceIdentity())) {
            throw new ConversionPreflightException(Reason.SOURCE_CHANGED);
        }
    }
}
