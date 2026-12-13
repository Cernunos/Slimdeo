// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch.Estimate;
import cernunos.slimdeo.application.batch.BatchWorkspaceReport.VolumeEstimate;
import cernunos.slimdeo.application.conversion.Av1Analysis;
import cernunos.slimdeo.application.conversion.MkvSizeEstimate.Range;
import cernunos.slimdeo.application.files.DestinationSpace;
import cernunos.slimdeo.application.files.DestinationSpace.Observation;
import cernunos.slimdeo.application.files.DestinationSpace.Target;
import cernunos.slimdeo.application.files.DestinationSpace.Volume;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.conversion.VolumeWorkspaceBudget;
import cernunos.slimdeo.domain.conversion.WorkspaceForecast;
import cernunos.slimdeo.domain.conversion.WorkspaceForecastModel;

/** Collects current volume observations and sends each sequence of estimated rows to the domain. */
final class EstimateBatchWorkspace {
    private EstimateBatchWorkspace() { }

    static BatchWorkspaceReport estimate(BatchPlan plan, List<Estimate> estimates, DestinationSpace space)
            throws InterruptedException {
        var targets = new LinkedHashMap<Integer, Target>();
        int unavailable = 0;
        for (int index = 0; index < plan.entries().size(); index++) {
            checkCancelled();
            var row = plan.entries().get(index);
            if (row.ready()) {
                targets.put(index, new Target(row.outputRoot().orElseThrow(), row.destination().orElseThrow()));
            } else if (row.problem().filter(problem -> problem == Problem.DESTINATION_UNAVAILABLE).isPresent()) {
                unavailable++;
            }
        }
        var observations = space.observe(List.copyOf(targets.values()));
        var forecasts = new LinkedHashMap<Integer, Optional<WorkspaceForecast>>();
        for (var estimate : estimates) {
            forecasts.put(estimate.index(), forecast(estimate));
        }
        var volumes = new LinkedHashMap<Volume, VolumeRows>();
        for (var row : targets.entrySet()) {
            checkCancelled();
            var target = row.getValue();
            var observation = observations.get(target);
            if (observation == null) {
                unavailable++;
            } else {
                add(volumes, target, observation, forecasts.getOrDefault(row.getKey(), Optional.empty()));
            }
        }
        var results = volumes.values().stream().map(VolumeRows::summarize).toList();
        return new BatchWorkspaceReport(results, unavailable);
    }

    private static void add(Map<Volume, VolumeRows> volumes, Target target, Observation observation,
                            Optional<WorkspaceForecast> forecast) {
        volumes.computeIfAbsent(observation.volume(),
                ignored -> new VolumeRows(target.destination().getParent(), observation)).rows.add(forecast);
    }

    private static Optional<WorkspaceForecast> forecast(Estimate estimate) {
        return estimate.analysis().flatMap(analysis -> forecast(analysis, estimate.targetVmaf()));
    }

    private static Optional<WorkspaceForecast> forecast(Av1Analysis analysis, int targetVmaf) {
        if (!(analysis.mkvSize() instanceof Range range)) {
            return Optional.empty();
        }
        return analysis.workspaceEvidence().flatMap(evidence ->
                WorkspaceForecastModel.estimate(evidence.media(), targetVmaf, evidence.preparedBytes(),
                        evidence.sampledMkvBytes(), analysis.sourceBytes(), range.estimateBytes(), range.maximumBytes()));
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Destination workspace estimate cancelled");
        }
    }

    private static final class VolumeRows {
        private final Path directory;
        private final Observation observation;
        private final List<Optional<WorkspaceForecast>> rows = new ArrayList<>();

        private VolumeRows(Path directory, Observation observation) {
            this.directory = directory;
            this.observation = observation;
        }

        private VolumeEstimate summarize() {
            var budget = VolumeWorkspaceBudget.sequential(rows);
            return new VolumeEstimate(observation.volume().name(), directory, observation.usableBytes(),
                    budget.peakBytes(), budget.coveredRows(), budget.totalRows());
        }
    }
}
