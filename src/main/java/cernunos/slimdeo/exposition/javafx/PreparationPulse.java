// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javafx.animation.AnimationTimer;
import cernunos.slimdeo.application.batch.PreparationObservations;
import cernunos.slimdeo.application.batch.PreparationDiagnostics;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Scope;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Status;
import cernunos.slimdeo.application.batch.RunPreparation;

/** One JavaFX-thread presentation lifecycle for any non-row preparation operation. */
final class PreparationPulse {
    private final AtomicReference<RunPreparation> pending = new AtomicReference<>();
    private PreparationObservations observations;
    private PreparationDiagnostics.Capture capture;
    private final PreparationDiagnostics diagnostics;
    private final Scope scope;
    private final AnimationTimer refresh;

    PreparationPulse(Messages messages, Consumer<BatchRun.Progress> presentation,
                     PreparationDiagnostics diagnostics, Scope scope) {
        this.diagnostics = diagnostics;
        this.scope = scope;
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
        finish(Status.SUPERSEDED);
        var receipt = diagnostics.start(scope);
        capture = receipt;
        observations = new PreparationObservations(value -> {
            pending.set(value);
            receipt.observe(value);
        });
        refresh.start();
        return observations;
    }

    void finish(Status status) {
        if (observations != null) {
            refresh.stop();
            observations.close();
            capture.finish(status);
            capture = null;
            observations = null;
            pending.set(null);
        }
    }

    boolean active() {
        return observations != null;
    }
}
