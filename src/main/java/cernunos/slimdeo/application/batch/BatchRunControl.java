// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

import cernunos.slimdeo.domain.batch.BatchQueue.Move;
import java.util.function.Consumer;

/** Accepts requests for one run and reports durable order at the boundaries between rows. */
public final class BatchRunControl {
    record MoveRequest(int index, Move direction) {
    }

    private final AtomicBoolean finishRequested = new AtomicBoolean();
    private final ConcurrentLinkedQueue<MoveRequest> moves = new ConcurrentLinkedQueue<>();
    private final Consumer<List<Integer>> showOrder;
    private final Consumer<RunPreparation> showPreparation;
    private volatile ExecutionMonitor monitor;

    public BatchRunControl(Consumer<List<Integer>> showOrder) {
        this(showOrder, ignored -> { });
    }

    public BatchRunControl(Consumer<List<Integer>> showOrder, Consumer<RunPreparation> showPreparation) {
        this.showOrder = Objects.requireNonNull(showOrder);
        this.showPreparation = Objects.requireNonNull(showPreparation);
    }

    /** Let the row in progress complete and leave the rest of the batch resumable. */
    public void finishAfterCurrent() {
        finishRequested.set(true);
    }

    /** Use the approved plan index, which is stable throughout this run. */
    public void movePending(int index, Move direction) {
        moves.add(new MoveRequest(index, Objects.requireNonNull(direction)));
    }

    void connect(ExecutionMonitor observations) {
        monitor = observations;
    }

    void disconnect() {
        monitor = null;
    }

    /** Presentation requests a heartbeat without any filesystem work. */
    public void heartbeat() {
        var observation = monitor;
        if (observation != null) {
            observation.heartbeat();
        }
    }

    boolean finishRequested() {
        return finishRequested.get();
    }

    List<MoveRequest> drainMoves() {
        var requests = new ArrayList<MoveRequest>();
        MoveRequest move;
        while ((move = moves.poll()) != null) {
            requests.add(move);
        }
        return requests;
    }

    void showPreparation(RunPreparation preparation) {
        showPreparation.accept(preparation);
    }

    void showOrder(List<Integer> order) {
        showOrder.accept(order);
    }
}
