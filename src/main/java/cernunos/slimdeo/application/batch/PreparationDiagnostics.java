// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.time.Duration;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import static cernunos.slimdeo.application.batch.DiagnosticObservationFields.readFields;
import static cernunos.slimdeo.application.batch.DiagnosticObservationFields.timingFields;

/** Bounded, best-effort diagnostic receipts, never authoritative queue or publication state. */
public final class PreparationDiagnostics implements AutoCloseable {
    public enum Scope {
        LAUNCH, RESTORE, DISCOVERY;

        public String fileName() {
            return name().toLowerCase(java.util.Locale.ROOT) + "-checkpoint.json";
        }

        public String previousFileName() {
            return "previous-" + fileName();
        }
    }

    public enum Status { IN_PROGRESS, COMPLETE, FAILED, CANCELLED, SUPERSEDED }

    public interface Store {
        void begin(Snapshot snapshot) throws IOException;
        /** Replace only the exact receipt last written by this capture. */
        boolean replace(Snapshot previous, Snapshot next) throws IOException;
    }

    public static final class Snapshot {
        private final Scope scope;
        private final Map<String, Object> fields;

        private Snapshot(Scope scope, Map<String, Object> fields) {
            this.scope = scope;
            this.fields = java.util.Collections.unmodifiableMap(fields);
        }

        public Scope scope() { return scope; }
        public Map<String, Object> fields() { return fields; }
    }

    private final Store store;
    private final LongSupplier clock;
    private final Map<Scope, Capture> current = new EnumMap<>(Scope.class);
    private final Map<Scope, Capture> previous = new EnumMap<>(Scope.class);
    private final Object storage = new Object();
    private final AtomicBoolean queued = new AtomicBoolean();
    private final ScheduledExecutorService writer;
    private final AtomicBoolean closed = new AtomicBoolean();

    public PreparationDiagnostics(Store store) {
        this(store, System::nanoTime, Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("slimdeo-preparation-diagnostic").factory()));
    }

    PreparationDiagnostics(Store store, LongSupplier clock, ScheduledExecutorService writer) {
        this.store = store;
        this.clock = clock;
        this.writer = writer;
        if (writer != null) {
            writer.scheduleWithFixedDelay(this::flush, 2, 2, TimeUnit.SECONDS);
        }
    }

    /** Must be called before starting JavaFX. Initial storage is attempted on the launcher thread. */
    public Capture launch() {
        var capture = create(Scope.LAUNCH);
        flush();
        return capture;
    }

    public Capture start(Scope scope) {
        var capture = create(scope);
        requestFlush();
        return capture;
    }

    private synchronized Capture create(Scope scope) {
        if (closed.get()) {
            throw new IllegalStateException("Preparation diagnostics are closed");
        }
        var capture = new Capture(scope);
        var old = current.put(scope, capture);
        if (old != null) {
            old.finish(Status.SUPERSEDED);
            previous.put(scope, old);
        }
        return capture;
    }

    private void requestFlush() {
        if (writer != null && !closed.get() && queued.compareAndSet(false, true)) {
            try {
                writer.execute(() -> {
                    queued.set(false);
                    flush();
                });
            } catch (java.util.concurrent.RejectedExecutionException stopped) {
                queued.set(false);
            }
        }
    }

    /** No state-map or observation lock is held during storage. Single writer, plus initial launcher flush. */
    void flush() {
        synchronized (storage) {
            for (Scope scope : Scope.values()) {
                List<Capture> captures;
                synchronized (this) {
                    captures = java.util.stream.Stream.of(previous.get(scope), current.get(scope))
                            .filter(java.util.Objects::nonNull).toList();
                }
                captures.forEach(Capture::persist);
                synchronized (this) {
                    if (captures.size() == 2 && captures.getLast().persisted != null) {
                        previous.remove(scope, captures.getFirst());
                    }
                }
            }
        }
    }

    /** Quiesce and forget pending receipts before the explicit local-data purge. Worker only. */
    public void forget() {
        synchronized (storage) {
            synchronized (this) {
                current.values().forEach(capture -> capture.finish(Status.CANCELLED));
                current.clear();
                previous.clear();
            }
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        synchronized (this) {
            current.values().forEach(capture -> capture.finish(Status.CANCELLED));
        }
        if (writer != null) {
            writer.execute(this::flush);
            writer.shutdown();
            try {
                if (!writer.awaitTermination(3, TimeUnit.SECONDS)) {
                    writer.shutdownNow();
                }
            } catch (InterruptedException stopped) {
                writer.shutdownNow();
                Thread.currentThread().interrupt();
            }
        } else {
            flush();
        }
    }

    public final class Capture {
        private final Scope scope;
        private final UUID receipt = UUID.randomUUID();
        private final long started = clock.getAsLong();
        private RunPreparation latest;
        private Status status = Status.IN_PROGRESS;
        private long ended;
        private Snapshot persisted;
        private boolean displaced;
        private boolean reportedStorageFailure;

        private Capture(Scope scope) {
            this.scope = scope;
        }

        public synchronized void observe(RunPreparation value) {
            if (status != Status.IN_PROGRESS) {
                return;
            }
            boolean transition = latest == null || latest.phase() != value.phase()
                    || !latest.read().map(read -> read.purpose()).equals(value.read().map(read -> read.purpose()));
            latest = value;
            if (transition) {
                requestFlush();
            }
        }

        public synchronized void finish(Status terminal) {
            if (status != Status.IN_PROGRESS || terminal == Status.IN_PROGRESS) {
                return;
            }
            status = terminal;
            ended = clock.getAsLong();
            requestFlush();
        }

        private synchronized Snapshot snapshot() {
            var fields = new LinkedHashMap<String, Object>();
            fields.put("format", "slimdeo-preparation-checkpoint");
            fields.put("schema", 1);
            fields.put("scope", scope.name());
            fields.put("receipt", receipt.toString());
            fields.put("status", status.name());
            fields.put("elapsed_ms", Duration.ofNanos((status == Status.IN_PROGRESS ? clock.getAsLong() : ended) - started).toMillis());
            if (latest != null) {
                fields.put("phase", latest.phase().name());
                latest.read().ifPresent(read -> readFields(fields, read));
                latest.timing().ifPresent(timing -> timingFields(fields, timing, false));
                latest.discovery().ifPresent(discovery -> discoveryFields(fields, discovery));
            }
            return new Snapshot(scope, fields);
        }

        private void persist() {
            if (displaced) {
                return;
            }
            var next = snapshot();
            if (persisted != null && persisted.fields().equals(next.fields())) {
                return;
            }
            try {
                if (persisted == null) {
                    store.begin(next);
                } else if (!store.replace(persisted, next)) {
                    displaced = true;
                    return;
                }
                persisted = next;
                reportedStorageFailure = false;
            } catch (IOException | SecurityException unavailable) {
                // Storage may be unavailable; this must not alter media processing or leak paths.
                if (!reportedStorageFailure) {
                    System.err.println("Slimdeo: preparation diagnostic storage unavailable");
                    reportedStorageFailure = true;
                }
            }
        }
    }

    private static void discoveryFields(Map<String, Object> fields, DiscoveryProgress progress) {
        switch (progress) {
            case DiscoveryProgress.Scan scan -> {
                fields.put("directories", scan.counts().directoriesVisited());
                fields.put("files", scan.counts().filesVisited());
                fields.put("candidates", scan.counts().videosFound());
            }
            case DiscoveryProgress.Count count -> {
                fields.put("completed", count.completed());
                fields.put("total", count.total());
            }
        }
    }
}
