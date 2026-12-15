// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.domain.conversion;

import java.util.BitSet;

/** Search of a descending CRF grid with a fixed two-point prefix and an optional first tail probe. */
public final class ProtectedCrfSearch {
    private final int size;
    private final BitSet tested = new BitSet();
    private int failed = -1;
    private int passed;
    private int next;
    private boolean descendingFallback;

    public ProtectedCrfSearch(int size) {
        if (size < 1) {
            throw new IllegalArgumentException("The CRF grid must contain at least one setting");
        }
        this.size = size;
        this.passed = size;
    }

    public boolean hasTrial() {
        return next < size;
    }

    public int trial() {
        return next;
    }

    public boolean acceptsAdvice() {
        return hasTrial() && failed == 1 && passed == size && tested.cardinality() == 2;
    }

    public boolean suggest(int index) {
        if (!acceptsAdvice() || index <= failed || index >= passed || index == next) {
            return false;
        }
        next = index;
        return true;
    }

    public void observe(boolean reachesTarget) {
        tested.set(next);
        if (descendingFallback) {
            if (reachesTarget) {
                passed = next;
                next = size;
            } else {
                next = tested.nextClearBit(next + 1);
            }
            return;
        }
        if (reachesTarget) {
            passed = next;
        } else {
            failed = next;
        }
        if (passed - failed > 1) {
            next = failed == 0 ? 1 : failed + (passed - failed) / 2;
        } else if (passed < size) {
            next = size;
        } else {
            // A failed isolated hint must not hide a feasible setting when no probe passed.
            descendingFallback = true;
            next = tested.nextClearBit(0);
        }
    }

    public int selection() {
        if (hasTrial()) {
            throw new IllegalStateException("The search still has a pending trial");
        }
        return Math.min(passed, size - 1);
    }
}
