// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.util.List;

/** Analysis stopped at a work limit before it could report a reliable measurement. */
public final class AnalysisBudgetExceededException extends IOException {
    private final List<StageCost> costs;

    public AnalysisBudgetExceededException(String message) {
        this(message, null);
    }

    public AnalysisBudgetExceededException(String message, Throwable cause) {
        this(message, cause, List.of());
    }

    private AnalysisBudgetExceededException(String message, Throwable cause, List<StageCost> costs) {
        super(message, cause);
        this.costs = List.copyOf(costs);
    }

    public List<StageCost> costs() {
        return costs;
    }

    AnalysisBudgetExceededException withCosts(List<StageCost> observedCosts) {
        return new AnalysisBudgetExceededException(getMessage(), this, observedCosts);
    }
}
