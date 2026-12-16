// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javafx.animation.AnimationTimer;
import cernunos.slimdeo.application.batch.PreparationObservations;
import cernunos.slimdeo.application.batch.RunPreparation;

/** One JavaFX-thread presentation lifecycle for any non-row preparation operation. */
final class PreparationPulse {
    private final AtomicReference<RunPreparation> pending = new AtomicReference<>();
    private PreparationObservations observations;
    private final AnimationTimer refresh;

    PreparationPulse(Messages messages, Consumer<BatchRun.Progress> presentation) {
        refresh = new AnimationTimer() {
            @Override
            public void handle(long now) {
                observations.heartbeat();
                var value = pending.getAndSet(null);
                if (value != null) {
                    presentation.accept(BatchRun.preparationProgress(messages, value));
                }
            }
        };
    }

    PreparationObservations start() {
        finish();
        observations = new PreparationObservations(pending::set);
        refresh.start();
        return observations;
    }

    void finish() {
        if (observations != null) {
            refresh.stop();
            observations.close();
            observations = null;
            pending.set(null);
        }
    }

    boolean active() {
        return observations != null;
    }
}
