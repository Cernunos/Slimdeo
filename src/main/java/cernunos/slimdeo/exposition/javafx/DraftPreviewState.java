// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.Optional;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.BatchWorkspaceReport;
import cernunos.slimdeo.application.batch.PlanAv1Batch.DraftInventory;
import cernunos.slimdeo.application.batch.PlanAv1Batch.ImportResult;
import cernunos.slimdeo.domain.batch.BatchPlan;

/** Owns the current draft. Each discovery and analysis is identified by its ticket, even for equal recipes. */
final class DraftPreviewState {
    record Discovery(BatchRequest request, Optional<DraftInventory> inventory) {
    }

    record Analysis(ImportResult preview) {
    }

    enum AnalysisOutcome { CURRENT, CANCELLED, OBSOLETE }

    private Optional<DraftInventory> inventory = Optional.empty();
    private Discovery discovery;
    private boolean discovering;
    private ImportResult preview;
    private Analysis analysis;
    private boolean cancellingAnalysis;
    private Optional<BatchWorkspaceReport> workspaceReport = Optional.empty();

    Discovery request(BatchRequest request, boolean fresh) {
        invalidate();
        if (fresh) {
            inventory = Optional.empty();
        }
        discovery = new Discovery(request, inventory);
        return discovery;
    }

    boolean start(Discovery ticket) {
        if (discovery == null || ticket != discovery || discovering) {
            return false;
        }
        discovering = true;
        return true;
    }

    boolean isDiscovering(Discovery ticket) {
        return discovering && ticket == discovery;
    }

    boolean complete(Discovery ticket, ImportResult result) {
        if (!finishDiscovery(ticket)) {
            return false;
        }
        preview = result;
        inventory = Optional.of(result.inventory());
        return true;
    }

    boolean fail(Discovery ticket) {
        return finishDiscovery(ticket);
    }

    private boolean finishDiscovery(Discovery ticket) {
        if (!isDiscovering(ticket)) {
            return false;
        }
        discovery = null;
        discovering = false;
        return true;
    }

    Optional<ImportResult> current() {
        return Optional.ofNullable(preview);
    }

    Optional<BatchWorkspaceReport> workspaceReport() {
        return workspaceReport;
    }

    boolean canApprove() {
        return preview != null && analysis == null && preview.plan().entries().stream().anyMatch(BatchPlan.Entry::ready);
    }

    Optional<ImportResult> approve() {
        if (!canApprove()) {
            return Optional.empty();
        }
        var approved = preview;
        discard();
        return Optional.of(approved);
    }

    boolean canAnalyze() {
        return preview != null && analysis == null
                && preview.plan().entries().stream().anyMatch(AnalyzeAv1Batch::canAnalyze);
    }

    Optional<Analysis> beginAnalysis() {
        if (!canAnalyze()) {
            return Optional.empty();
        }
        analysis = new Analysis(preview);
        workspaceReport = Optional.empty();
        return Optional.of(analysis);
    }

    boolean isAnalyzing(Analysis ticket) {
        return analysis != null && ticket == analysis && !cancellingAnalysis;
    }

    boolean cancelAnalysis() {
        if (analysis == null || cancellingAnalysis) {
            return false;
        }
        cancellingAnalysis = true;
        return true;
    }

    AnalysisOutcome finishAnalysis(Analysis ticket, Optional<BatchWorkspaceReport> report) {
        if (analysis == null || ticket != analysis) {
            return AnalysisOutcome.OBSOLETE;
        }
        var outcome = cancellingAnalysis ? AnalysisOutcome.CANCELLED : AnalysisOutcome.CURRENT;
        if (outcome == AnalysisOutcome.CURRENT) {
            workspaceReport = report;
        }
        analysis = null;
        cancellingAnalysis = false;
        return outcome;
    }

    void discard() {
        invalidate();
        inventory = Optional.empty();
    }

    private void invalidate() {
        discovery = null;
        discovering = false;
        preview = null;
        analysis = null;
        cancellingAnalysis = false;
        workspaceReport = Optional.empty();
    }
}
