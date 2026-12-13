// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.domain.batch;

import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import cernunos.slimdeo.domain.conversion.BatchRecipe;

/** An immutable snapshot of the rows presented to the user before starting a batch. */
public record BatchPlan(List<Entry> entries) {
    public BatchPlan {
        entries = List.copyOf(entries);
    }

    public long readyCount() {
        return entries.stream().filter(Entry::ready).count();
    }

    /** Builds a new preview and keeps the original order when flagging competing destinations. */
    public static BatchPlan resolveDestinations(List<Entry> draftRows) {
        var entries = new ArrayList<>(draftRows);
        markDestinationConflicts(entries);
        return new BatchPlan(entries);
    }

    /** Ready plan indices in their original order, before any execution moves. */
    public List<Integer> readyOrder() {
        return IntStream.range(0, entries.size()).filter(index -> entries.get(index).ready()).boxed().toList();
    }

    public boolean acceptsExecutionOrder(List<Integer> order) {
        var ready = new HashSet<>(readyOrder());
        return order.size() == ready.size() && order.stream().allMatch(ready::remove);
    }

    private static void markDestinationConflicts(List<Entry> entries) {
        var destinationCounts = new HashMap<String, Integer>();
        var requiredDirectories = new HashSet<String>();
        for (Entry entry : entries) {
            if (entry.ready()) {
                Path output = entry.destination().orElseThrow();
                destinationCounts.merge(portablePathKey(output), 1, Integer::sum);
                for (Path parent = output.getParent(); parent != null; parent = parent.getParent()) {
                    requiredDirectories.add(portablePathKey(parent));
                }
            }
        }
        Set<String> overlappingPaths = new HashSet<>(requiredDirectories);
        overlappingPaths.retainAll(destinationCounts.keySet());
        entries.replaceAll(entry -> {
            if (!entry.ready()) {
                return entry;
            }
            Path output = entry.destination().orElseThrow();
            String key = portablePathKey(output);
            if (destinationCounts.get(key) > 1) {
                return entry.withProblem(Problem.DUPLICATE_DESTINATION);
            }
            for (Path path = output; path != null; path = path.getParent()) {
                if (overlappingPaths.contains(portablePathKey(path))) {
                    return entry.withProblem(Problem.DESTINATION_OVERLAP);
                }
            }
            return entry;
        });
    }

    private static String portablePathKey(Path path) {
        String folded = path.toString().toUpperCase(Locale.ROOT);
        return Normalizer.normalize(folded, Normalizer.Form.NFC);
    }

    public enum Problem {
        SOURCE_UNAVAILABLE, DUPLICATE_SOURCE, INVALID_SUFFIX, INVALID_DESTINATION_NAME, DESTINATION_UNAVAILABLE,
        DESTINATION_EXISTS, DUPLICATE_DESTINATION, DESTINATION_OVERLAP, INVALID_NAME_TEMPLATE,
        SOURCE_PROFILE_UNQUALIFIED, SOURCE_CONTENT_UNREADABLE, SOURCE_CONTENT_UNCONFIRMED, SOURCE_NO_VIDEO,
        SOURCE_CHANGED, SOURCE_DOWNLOAD_REQUIRED, VERIFIED_OUTPUT_EXCLUDED;

        public boolean preventsSourceAnalysis() {
            return switch (this) {
                case DUPLICATE_SOURCE, SOURCE_CHANGED, SOURCE_PROFILE_UNQUALIFIED, SOURCE_CONTENT_UNREADABLE,
                     SOURCE_CONTENT_UNCONFIRMED, SOURCE_NO_VIDEO, SOURCE_DOWNLOAD_REQUIRED, VERIFIED_OUTPUT_EXCLUDED -> true;
                default -> false;
            };
        }
    }

    public record Entry(Path source, Optional<FileIdentity> sourceIdentity, Optional<Path> outputRoot,
                        Optional<Path> destination, Optional<Problem> problem, Optional<BatchRecipe> recipeOverride) {
        public Entry(Path source, Optional<FileIdentity> sourceIdentity, Optional<Path> outputRoot,
                     Optional<Path> destination, Optional<Problem> problem) {
            this(source, sourceIdentity, outputRoot, destination, problem, Optional.empty());
        }

        public Entry {
            Objects.requireNonNull(recipeOverride);
            if (problem.isEmpty() && (sourceIdentity.isEmpty() || outputRoot.isEmpty() || destination.isEmpty())) {
                throw new IllegalArgumentException("A ready row requires a source identity and a destination");
            }
        }

        public boolean ready() {
            return problem.isEmpty();
        }

        public BatchRecipe recipeOr(BatchRecipe defaults) {
            return recipeOverride.orElse(defaults);
        }

        public Entry withRecipe(BatchRecipe recipe) {
            return new Entry(source, sourceIdentity, outputRoot, destination, problem, Optional.of(recipe));
        }

        public Entry withProblem(Problem problem) {
            return new Entry(source, sourceIdentity, outputRoot, destination, Optional.of(problem), recipeOverride);
        }
    }
}
