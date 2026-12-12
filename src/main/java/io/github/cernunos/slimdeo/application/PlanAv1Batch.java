// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import io.github.cernunos.slimdeo.application.BatchFiles.FileIdentity;
import io.github.cernunos.slimdeo.application.BatchPlan.Entry;
import io.github.cernunos.slimdeo.application.BatchPlan.Problem;
import io.github.cernunos.slimdeo.domain.Av1OutputNaming;

/** Builds the preview without creating directories or opening an encoder. */
public final class PlanAv1Batch {
    private final BatchFiles files;

    public PlanAv1Batch(BatchFiles files) {
        this.files = files;
    }

    public boolean isImportDirectory(Path input) throws IOException {
        return files.isImportDirectory(input);
    }

    public BatchPlan plan(BatchRequest request) throws IOException, InterruptedException {
        Optional<Path> outputRoot = request.outputDirectory().map(PlanAv1Batch::absolute);
        Set<Path> excluded = request.excludedSources().stream().map(PlanAv1Batch::absolute)
                .collect(Collectors.toUnmodifiableSet());
        var sources = new ArrayList<Source>();
        for (Path file : request.files()) {
            sources.add(new Source(absolute(file), Optional.empty()));
        }
        for (var folder : request.folders()) {
            checkCancelled();
            Path directory = absolute(folder.directory());
            try {
                for (Path file : files.scan(directory, folder.recursive(), outputRoot)) {
                    Path source = absolute(file);
                    sources.add(new Source(source, Optional.of(directory.relativize(source.getParent()))));
                }
            } catch (IOException failure) {
                throw new BatchImportException(directory, failure);
            }
        }

        var entries = new ArrayList<Entry>();
        var distinctPaths = new HashSet<Path>();
        var distinctKeys = new HashSet<String>();
        var occurrences = new HashMap<Path, Integer>();
        boolean validSuffix = Av1OutputNaming.validSuffix(request.suffix());
        var template = request.nameTemplate().flatMap(Av1OutputNaming::template);
        for (Source source : sources) {
            checkCancelled();
            if (excluded.contains(source.path())) {
                continue;
            }
            if (!request.excludedOccurrences().isEmpty()) {
                int ordinal = occurrences.merge(source.path(), 1, Integer::sum);
                if (request.excludedOccurrences().contains(new BatchRequest.InputOccurrence(source.path(), ordinal))) {
                    continue;
                }
            }
            Entry entry = preview(source, request, outputRoot, validSuffix, template, entries.size() + 1);
            if (entry.sourceIdentity().isPresent()) {
                FileIdentity identity = entry.sourceIdentity().orElseThrow();
                boolean newPath = distinctPaths.add(identity.canonicalPath());
                boolean newFile = identity.fileKey().map(distinctKeys::add).orElse(true);
                if (!newPath || !newFile) {
                    entry = entry.withProblem(Problem.DUPLICATE_SOURCE);
                }
            }
            entries.add(entry);
        }
        markDestinationConflicts(entries);
        return new BatchPlan(entries);
    }

    private Entry preview(Source source, BatchRequest request, Optional<Path> outputRoot, boolean validSuffix,
                          Optional<Av1OutputNaming.Template> template, int index) {
        Optional<FileIdentity> sourceIdentity = readIdentity(source.path());
        if (sourceIdentity.isEmpty()) {
            return blocked(source, sourceIdentity, Problem.SOURCE_UNAVAILABLE);
        }
        if (request.nameTemplate().isPresent() && template.isEmpty()) {
            return blocked(source, sourceIdentity, Problem.INVALID_NAME_TEMPLATE);
        }
        if (template.isEmpty() && !validSuffix) {
            return blocked(source, sourceIdentity, Problem.INVALID_SUFFIX);
        }
        String sourceName = source.path().getFileName().toString();
        var outputName = template.isPresent()
                ? template.orElseThrow().outputName(sourceName, request.targetVmaf(), index)
                : Av1OutputNaming.outputName(sourceName, request.suffix());
        if (outputName.isEmpty()) {
            return blocked(source, sourceIdentity, Problem.INVALID_DESTINATION_NAME);
        }
        Path root = outputRoot.orElseGet(() -> sourceIdentity.orElseThrow().canonicalPath().getParent());
        Path destinationFolder = request.preserveStructure() && outputRoot.isPresent()
                ? source.relativeParent().map(root::resolve).orElse(root) : root;
        Path destination = destinationFolder.resolve(outputName.orElseThrow());
        return new Entry(source.path(), sourceIdentity, Optional.of(root), Optional.of(destination),
                outputProblem(root, destination));
    }

    private static Entry blocked(Source source, Optional<FileIdentity> identity, Problem problem) {
        return new Entry(source.path(), identity, Optional.empty(), Optional.empty(), Optional.of(problem));
    }

    private Optional<FileIdentity> readIdentity(Path source) {
        try {
            return files.sourceIdentity(source);
        } catch (IOException unavailable) {
            return Optional.empty();
        }
    }

    private Optional<Problem> outputProblem(Path root, Path destination) {
        try {
            return switch (files.inspectOutput(root, destination)) {
                case AVAILABLE -> Optional.empty();
                case EXISTS -> Optional.of(Problem.DESTINATION_EXISTS);
                case UNAVAILABLE -> Optional.of(Problem.DESTINATION_UNAVAILABLE);
            };
        } catch (IOException unavailable) {
            return Optional.of(Problem.DESTINATION_UNAVAILABLE);
        }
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

    private static Path absolute(Path path) {
        return path.toAbsolutePath().normalize();
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Batch planning interrupted");
        }
    }

    private record Source(Path path, Optional<Path> relativeParent) {
    }
}
