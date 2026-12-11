// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import io.github.cernunos.slimdeo.application.ConversionWorkspace.SourceStaging;
import io.github.cernunos.slimdeo.application.ConvertAv1.Step;

/** Records phase boundaries and samples otherwise short-lived files at regular intervals. */
final class StageCosts implements AutoCloseable {
    private static final long SAMPLE_INTERVAL_MILLIS = 250;
    private static final ScheduledExecutorService SAMPLER =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("slimdeo-staging-size").factory());

    private final EnumMap<Step, StageCost> completed = new EnumMap<>(Step.class);
    private Step step;
    private long started;
    private SourceStaging staging;
    private AtomicLong peak;
    private ScheduledFuture<?> sampling;

    void begin(Step next) {
        finish();
        step = next;
        started = System.nanoTime();
        if (staging != null) {
            attach(staging);
        }
    }

    void attach(SourceStaging sourceStaging) {
        staging = sourceStaging;
        var maximum = new AtomicLong(-1);
        peak = maximum;
        observe(sourceStaging, maximum);
        sampling = SAMPLER.scheduleWithFixedDelay(() -> observe(sourceStaging, maximum),
                SAMPLE_INTERVAL_MILLIS, SAMPLE_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
    }

    List<StageCost> completed() {
        return List.copyOf(completed.values());
    }

    @Override
    public void close() {
        finish();
    }

    void finish() {
        if (step == null) {
            return;
        }
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
        long maximum = -1;
        if (sampling != null) {
            sampling.cancel(false);
            sampling = null;
            observe(staging, peak);
            maximum = peak.get();
        }
        var cost = new StageCost(step, elapsed, bytes(maximum));
        completed.merge(step, cost, StageCosts::combine);
        step = null;
    }

    private static void observe(SourceStaging source, AtomicLong maximum) {
        source.temporaryBytes().ifPresent(size -> maximum.accumulateAndGet(size, Math::max));
    }

    private static StageCost combine(StageCost first, StageCost next) {
        long maximum = Math.max(first.observedTemporaryBytes().orElse(-1), next.observedTemporaryBytes().orElse(-1));
        return new StageCost(first.step(), first.elapsed().plus(next.elapsed()), bytes(maximum));
    }

    private static OptionalLong bytes(long maximum) {
        return maximum < 0 ? OptionalLong.empty() : OptionalLong.of(maximum);
    }
}
