// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;
import io.github.cernunos.slimdeo.domain.QualityTarget;

/** Searchable summary of a saved report, independent of current media availability. */
public final class BatchHistory {
    private BatchHistory() {
    }

    public record Entry(UUID id, Instant archivedAt, int targetVmaf, List<String> sourceNames,
                        Map<Phase, Integer> counts) {
        public Entry {
            Objects.requireNonNull(id);
            Objects.requireNonNull(archivedAt);
            QualityTarget.forPoints(targetVmaf);
            sourceNames = List.copyOf(sourceNames);
            counts = Map.copyOf(counts);
            if (counts.values().stream().anyMatch(count -> count < 0)
                    || counts.values().stream().mapToLong(Integer::longValue).sum() != sourceNames.size()) {
                throw new IllegalArgumentException("The history counts must describe every row");
            }
        }

        public int rowCount() {
            return sourceNames.size();
        }

        public String firstSourceName() {
            return sourceNames.isEmpty() ? "" : sourceNames.getFirst();
        }

        public int count(Phase phase) {
            return counts.getOrDefault(phase, 0);
        }

        public static Entry from(StoredBatch batch, Instant archivedAt) {
            var counts = new EnumMap<Phase, Integer>(Phase.class);
            for (var row : batch.rows()) {
                counts.merge(row.phase(), 1, Integer::sum);
            }
            var names = batch.plan().entries().stream().map(entry -> {
                var name = entry.source().getFileName();
                return name == null ? "" : name.toString();
            }).toList();
            return new Entry(batch.id(), archivedAt, batch.targetVmaf(), names, counts);
        }
    }
}
