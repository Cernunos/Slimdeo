// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Pattern;
import io.github.cernunos.slimdeo.application.BatchHistory;
import io.github.cernunos.slimdeo.application.BatchStoreException;
import io.github.cernunos.slimdeo.application.BatchStoreException.Reason;
import io.github.cernunos.slimdeo.application.StoredBatch;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;
import io.github.cernunos.slimdeo.infrastructure.files.BatchStateCodec.Snapshot;

import static io.github.cernunos.slimdeo.infrastructure.files.BatchStateCodec.MAX_ROW_BYTES;
import static io.github.cernunos.slimdeo.infrastructure.files.BatchStateCodec.MAX_ROWS;
import static io.github.cernunos.slimdeo.infrastructure.files.BatchStateCodec.MAX_SNAPSHOT_BYTES;
import static io.github.cernunos.slimdeo.infrastructure.files.BatchStateCodec.put;

/** Freezes the plan and the existing row generation under the state directory's exclusive lock. */
final class LocalBatchArchive {
    private static final String SCHEMA = "1";
    private static final String ID_PATTERN = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    private static final Pattern INDEX_NAME = Pattern.compile("archive-(" + ID_PATTERN + ")\\.properties");
    private static final Pattern DETAILS_NAME = Pattern.compile("report-" + ID_PATTERN + "\\.properties");
    private static final Pattern ROW_NAME = Pattern.compile("row-" + ID_PATTERN + "-[0-9]+\\.properties");
    private final LocalStateFiles files;

    LocalBatchArchive(LocalStateFiles files) {
        this.files = files;
    }

    void save(Snapshot plan, StoredBatch completed, Instant date) throws IOException {
        var indexed = new Indexed(BatchHistory.Entry.from(completed, date), plan.generation(), false);
        var previous = readIndex(completed.id());
        if (previous.filter(old -> !old.generation().equals(plan.generation()) || old.deleting()).isPresent()) {
            throw new BatchStoreException(Reason.CHANGED);
        }
        // The small searchable index publishes the report only after the plan is saved. The active
        // reference remains in place until the caller detaches it, so a stopped write is repeatable.
        files.replace(detailsName(completed.id()), BatchStateCodec.encodeSnapshot(plan), MAX_SNAPSHOT_BYTES);
        files.replace(indexName(completed.id()), indexed.encode(), MAX_SNAPSHOT_BYTES);
    }

    List<BatchHistory.Entry> history(Optional<Snapshot> active, boolean activeKnown) throws IOException {
        var entries = new ArrayList<BatchHistory.Entry>();
        BatchStoreException damaged = null;
        for (UUID id : reportIds()) {
            if (active.filter(row -> row.batch().id().equals(id)).isPresent()) {
                continue;
            }
            Optional<Indexed> indexed;
            try {
                indexed = readIndex(id);
            } catch (BatchStoreException unreadable) {
                damaged = unreadable;
                continue;
            }
            if (indexed.isEmpty()) {
                continue;
            }
            var index = indexed.orElseThrow();
            if (!index.deleting()) {
                entries.add(index.entry());
            } else if (activeKnown && active.filter(row -> row.generation().equals(index.generation())).isEmpty()) {
                try {
                    remove(index);
                } catch (IOException blocked) {
                    // Retry the already requested deletion when the state files are available again.
                }
            }
        }
        if (entries.isEmpty() && damaged != null) {
            throw damaged;
        }
        entries.sort(Comparator.comparing(BatchHistory.Entry::archivedAt).reversed().thenComparing(BatchHistory.Entry::id));
        return List.copyOf(entries);
    }

    Optional<Snapshot> load(UUID id, Optional<UUID> activeId) throws IOException {
        if (activeId.filter(id::equals).isPresent()) {
            return Optional.empty();
        }
        var index = readIndex(id).filter(saved -> !saved.deleting());
        return index.isPresent() ? Optional.of(readDetails(index.orElseThrow())) : Optional.empty();
    }

    List<UUID> reportIds() throws IOException {
        return files.names(INDEX_NAME.asMatchPredicate()).stream().map(LocalBatchArchive::archivedId).toList();
    }

    Optional<Snapshot> loadWithPublishedOutputs(UUID id) throws IOException {
        var index = readIndex(id).filter(saved -> !saved.deleting() && saved.entry().count(Phase.PUBLISHED) > 0);
        return index.isPresent() ? Optional.of(readDetails(index.orElseThrow())) : Optional.empty();
    }

    void delete(UUID id, Optional<Snapshot> active) throws IOException {
        var indexed = readIndex(id);
        if (active.filter(snapshot -> snapshot.batch().id().equals(id)
                || indexed.filter(index -> index.generation().equals(snapshot.generation())).isPresent()).isPresent()) {
            throw new BatchStoreException(Reason.CHANGED);
        }
        if (indexed.isEmpty()) {
            return;
        }
        var index = indexed.orElseThrow();
        if (!index.deleting()) {
            readDetails(index);
            // An interrupted deletion must stay invisible until all its state records are removed.
            files.replace(indexName(id), new Indexed(index.entry(), index.generation(), true).encode(),
                    MAX_SNAPSHOT_BYTES);
        }
        remove(index);
    }

    boolean keepsRows(Snapshot snapshot) throws IOException {
        return readIndex(snapshot.batch().id()).filter(index -> index.generation().equals(snapshot.generation()))
                .isPresent();
    }

    void deleteRows(UUID generation) throws IOException {
        for (String name : rowFiles(generation)) {
            files.delete(name);
        }
    }

    void purge() throws IOException {
        for (String file : files.names(name -> INDEX_NAME.matcher(name).matches() || DETAILS_NAME.matcher(name).matches()
                || ROW_NAME.matcher(name).matches())) {
            files.delete(file);
        }
    }

    private void remove(Indexed indexed) throws IOException {
        var id = indexed.entry().id();
        for (String name : rowFiles(indexed.generation())) {
            var row = files.read(name, MAX_ROW_BYTES);
            if (row.isEmpty()) {
                continue;
            }
            if (!id.toString().equals(row.orElseThrow().getProperty("batch.id"))) {
                throw new BatchStoreException(Reason.CORRUPT);
            }
            files.delete(name);
        }
        files.delete(detailsName(id));
        files.delete(indexName(id));
    }

    private List<String> rowFiles(UUID generation) throws IOException {
        String prefix = "row-" + generation + "-";
        return files.names(name -> name.startsWith(prefix) && ROW_NAME.matcher(name).matches());
    }

    private Optional<Indexed> readIndex(UUID id) throws IOException {
        try {
            var data = files.read(indexName(id), MAX_SNAPSHOT_BYTES);
            return data.isPresent() ? Optional.of(Indexed.decode(data.orElseThrow(), id)) : Optional.empty();
        } catch (IOException | IllegalArgumentException | DateTimeException malformed) {
            throw new BatchStoreException(Reason.CORRUPT, malformed);
        }
    }

    private Snapshot readDetails(Indexed indexed) throws IOException {
        try {
            var data = files.read(detailsName(indexed.entry().id()), MAX_SNAPSHOT_BYTES)
                    .orElseThrow(() -> new IOException("Missing saved batch details"));
            var saved = BatchStateCodec.decodeSnapshot(data);
            if (!saved.generation().equals(indexed.generation()) || !saved.batch().id().equals(indexed.entry().id())
                    || saved.batch().targetVmaf() != indexed.entry().targetVmaf()
                    || saved.batch().rows().size() != indexed.entry().rowCount()) {
                throw new IOException("The report does not match the batch history");
            }
            return saved;
        } catch (IOException malformed) {
            throw new BatchStoreException(Reason.CORRUPT, malformed);
        }
    }

    private static UUID archivedId(String file) {
        return UUID.fromString(file.substring("archive-".length(), file.length() - ".properties".length()));
    }

    private static String indexName(UUID id) {
        return "archive-" + id + ".properties";
    }

    private static String detailsName(UUID id) {
        return "report-" + id + ".properties";
    }

    private record Indexed(BatchHistory.Entry entry, UUID generation, boolean deleting) {
        Properties encode() {
            var data = new Properties();
            put(data, "schema", SCHEMA);
            put(data, "id", entry.id());
            put(data, "generation", generation);
            put(data, "archivedAt", entry.archivedAt());
            put(data, "deleting", deleting);
            put(data, "target", entry.targetVmaf());
            put(data, "rows", entry.sourceNames().size());
            for (int index = 0; index < entry.sourceNames().size(); index++) {
                put(data, "source." + index, entry.sourceNames().get(index));
            }
            entry.counts().forEach((phase, count) -> put(data, "count." + phase, count));
            return data;
        }

        static Indexed decode(Properties data, UUID id) {
            if (!SCHEMA.equals(data.getProperty("schema")) || !id.equals(UUID.fromString(required(data, "id")))) {
                throw new IllegalArgumentException("Invalid batch history index");
            }
            int rows = Integer.parseInt(required(data, "rows"));
            if (rows < 0 || rows > MAX_ROWS) {
                throw new IllegalArgumentException("Invalid archived row count");
            }
            var sources = new ArrayList<String>(rows);
            for (int index = 0; index < rows; index++) {
                sources.add(required(data, "source." + index));
            }
            var counts = new EnumMap<Phase, Integer>(Phase.class);
            for (Phase phase : Phase.values()) {
                String count = data.getProperty("count." + phase);
                if (count != null) {
                    counts.put(phase, Integer.parseInt(count));
                }
            }
            var entry = new BatchHistory.Entry(id, Instant.parse(required(data, "archivedAt")),
                    Integer.parseInt(required(data, "target")), sources, counts);
            boolean deleting = switch (required(data, "deleting")) {
                case "true" -> true;
                case "false" -> false;
                default -> throw new IllegalArgumentException("Invalid archive deletion state");
            };
            return new Indexed(entry, UUID.fromString(required(data, "generation")), deleting);
        }

        private static String required(Properties data, String field) {
            var value = data.getProperty(field);
            if (value == null) {
                throw new IllegalArgumentException("Missing archive field: " + field);
            }
            return value;
        }
    }
}
