// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.domain.batch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalInt;
import java.util.function.IntPredicate;

/** Orders original plan indices. It never relocates a planned entry or a stored verdict. */
public final class BatchQueue {
    public enum Move { EARLIER, LATER }

    private final List<Integer> order;
    private final IntPredicate isWaiting;
    private int position;

    public BatchQueue(List<Integer> order, IntPredicate isWaiting) {
        this.order = new ArrayList<>(order);
        this.isWaiting = isWaiting;
    }

    public List<Integer> order() {
        return List.copyOf(order);
    }

    public boolean move(int index, Move direction) {
        int current = order.indexOf(index);
        if (current < position || !waiting(index)) {
            return false;
        }
        int step = direction == Move.EARLIER ? -1 : 1;
        for (int neighbor = current + step; neighbor >= position && neighbor < order.size(); neighbor += step) {
            if (waiting(order.get(neighbor))) {
                Collections.swap(order, current, neighbor);
                return true;
            }
        }
        return false;
    }

    public OptionalInt next() {
        while (position < order.size()) {
            int index = order.get(position++);
            if (waiting(index)) {
                return OptionalInt.of(index);
            }
        }
        return OptionalInt.empty();
    }

    public boolean waiting(int index) {
        return isWaiting.test(index);
    }
}
