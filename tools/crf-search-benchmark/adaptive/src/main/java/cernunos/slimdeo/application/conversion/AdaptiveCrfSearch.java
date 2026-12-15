// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

/** Reproduces the grid replay's highest-first dichotomy over descending CRFs. */
final class AdaptiveCrfSearch {
    private final int size;
    private int failed = -1;
    private int passed;
    private int index;

    AdaptiveCrfSearch(int size) {
        if (size <= 0) {
            throw new IllegalArgumentException("The CRF grid must contain at least one setting");
        }
        this.size = size;
        this.passed = size;
    }

    boolean hasTrial() {
        return passed - failed > 1;
    }

    int trial() {
        return index;
    }

    void observe(boolean passes) {
        if (passes) {
            passed = index;
        } else {
            failed = index;
        }
        index = failed + (passed - failed) / 2;
    }

    int selection() {
        if (hasTrial()) {
            throw new IllegalStateException("The search still has a pending trial");
        }
        return Math.min(passed, size - 1);
    }
}
