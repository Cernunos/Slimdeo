// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalInt;
import io.github.cernunos.slimdeo.application.BatchRunControl.Move;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;

/** Orders original plan indices. It never relocates a planned entry or a stored verdict. */
final class BatchQueue {
    private final List<Integer> order;
    private final List<StoredRow> rows;
    private int position;

    BatchQueue(List<Integer> order, List<StoredRow> rows) {
        this.order = new ArrayList<>(order);
        this.rows = rows;
    }

    List<Integer> order() {
        return List.copyOf(order);
    }

    boolean move(int index, Move direction) {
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

    OptionalInt next() {
        while (position < order.size()) {
            int index = order.get(position++);
            if (waiting(index)) {
                return OptionalInt.of(index);
            }
        }
        return OptionalInt.empty();
    }

    boolean waiting(int index) {
        var phase = rows.get(index).phase();
        return phase == Phase.PENDING || phase == Phase.INTERRUPTED;
    }
}
