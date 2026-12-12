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
import java.util.function.Consumer;
import java.util.stream.Collectors;
import io.github.cernunos.slimdeo.application.BatchFiles.FileIdentity;
import io.github.cernunos.slimdeo.application.BatchFiles.ScanIssue;
import io.github.cernunos.slimdeo.application.BatchFiles.ScanProgress;
import io.github.cernunos.slimdeo.application.BatchPlan.Entry;
import io.github.cernunos.slimdeo.application.BatchPlan.Problem;
import io.github.cernunos.slimdeo.domain.Av1OutputNaming;

/** Builds the preview without creating directories or opening an encoder. */
public final class PlanAv1Batch {
    private final BatchFiles files;
    private final VideoContentProbe contentProbe;

    public PlanAv1Batch(BatchFiles files) {
        this(files, ignored -> new VideoContentProbe.Observation(VideoContentProbe.Result.UNAVAILABLE, false));
    }

    public PlanAv1Batch(BatchFiles files, VideoContentProbe contentProbe) {
        this.files = files;
        this.contentProbe = contentProbe;
    }

    public boolean isImportDirectory(Path input) throws IOException {
        return files.isImportDirectory(input);
    }

    public BatchPlan plan(BatchRequest request) throws IOException, InterruptedException {
        return plan(request, ignored -> {}).plan();
    }

    public ImportResult plan(BatchRequest request, Consumer<ScanProgress> onProgress) throws InterruptedException {
        Optional<Path> outputRoot = request.outputDirectory().map(PlanAv1Batch::absolute);
        Set<Path> excludedOutputRoots = outputRoot.map(Set::of).orElseGet(Set::of);
        Set<Path> excluded = request.excludedSources().stream().map(PlanAv1Batch::absolute)
                .collect(Collectors.toUnmodifiableSet());
        var content = request.contentSearch() ? Optional.of(new ContentSearch(contentProbe)) : Optional.<ContentSearch>empty();
        var sources = new ArrayList<Source>();
        for (Path file : request.files()) {
            Path source = absolute(file);
            if (content.isPresent() && !excluded.contains(source)) {
                content.orElseThrow().inspect(source, true);
            }
            sources.add(new Source(source, Optional.empty()));
        }
        var issues = new ArrayList<ScanIssue>();
        var imported = new ScanProgress(0, 0, 0);
        for (var folder : request.folders()) {
            checkCancelled();
            Path directory = absolute(folder.directory());
            ScanProgress previous = imported;
            var scan = files.scan(directory, folder.recursive(), excludedOutputRoots,
                    progress -> onProgress.accept(previous.plus(progress)), path -> {
                        if (content.isEmpty()) {
                            return BatchFiles.hasVideoExtension(path);
                        }
                        Path source = absolute(path);
                        return !excluded.contains(source) && content.orElseThrow().inspect(source, false);
                    });
            imported = previous.plus(scan.progress());
            issues.addAll(scan.issues());
            for (Path file : scan.sources()) {
                checkCancelled();
                Path source = absolute(file);
                sources.add(new Source(source, Optional.of(directory.relativize(source.getParent()))));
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
            var options = request.rowOptions().getOrDefault(source.path(), BatchRequest.RowOptions.INHERITED);
            var problem = content.flatMap(search -> search.problem(source.path()));
            Entry entry = preview(source, request, outputRoot, validSuffix, template, options, entries.size() + 1, problem);
            if (!options.isInherited()) {
                entry = entry.withRecipe(options.resolveRecipe(request.defaultRecipe()));
            }
            if (entry.sourceIdentity().isPresent()) {
                FileIdentity identity = entry.sourceIdentity().orElseThrow();
                boolean newPath = distinctPaths.add(identity.canonicalPath());
                boolean newFile = identity.fileKey().map(distinctKeys::add).orElse(true);
                if ((!newPath || !newFile) && problem.isEmpty()) {
                    entry = entry.withProblem(Problem.DUPLICATE_SOURCE);
                }
            }
            entries.add(entry);
        }
        markDestinationConflicts(entries);
        checkCancelled();
        return new ImportResult(new BatchPlan(entries), issues, request.defaultRecipe(),
                content.map(ContentSearch::report).orElse(ContentDiscovery.OFF));
    }

    private Entry preview(Source source, BatchRequest request, Optional<Path> outputRoot, boolean validSuffix,
                          Optional<Av1OutputNaming.Template> template, BatchRequest.RowOptions options,
                          int index, Optional<Problem> contentProblem) {
        Optional<FileIdentity> sourceIdentity = readIdentity(source.path());
        if (sourceIdentity.isEmpty()) {
            return blocked(source, sourceIdentity, Problem.SOURCE_UNAVAILABLE);
        }
        if (contentProblem.isPresent()) {
            return blocked(source, sourceIdentity, contentProblem.orElseThrow());
        }
        var rowSuffix = options.suffix();
        if (rowSuffix.isEmpty() && request.nameTemplate().isPresent() && template.isEmpty()) {
            return blocked(source, sourceIdentity, Problem.INVALID_NAME_TEMPLATE);
        }
        if (rowSuffix.map(suffix -> !Av1OutputNaming.validSuffix(suffix))
                .orElse(template.isEmpty() && !validSuffix)) {
            return blocked(source, sourceIdentity, Problem.INVALID_SUFFIX);
        }
        String sourceName = source.path().getFileName().toString();
        int target = options.targetVmaf().orElse(request.defaultRecipe().targetVmaf());
        var outputName = rowSuffix.isPresent() || template.isEmpty()
                ? Av1OutputNaming.outputName(sourceName, rowSuffix.orElse(request.suffix()))
                : template.orElseThrow().outputName(sourceName, target, index);
        if (outputName.isEmpty()) {
            return blocked(source, sourceIdentity, Problem.INVALID_DESTINATION_NAME);
        }
        var rowRoot = options.outputDirectory();
        Path root = rowRoot.or(() -> outputRoot).orElseGet(() -> sourceIdentity.orElseThrow().canonicalPath().getParent());
        Path destinationFolder = rowRoot.isEmpty() && request.preserveStructure() && outputRoot.isPresent()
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

    /** Keeps import diagnostics with the draft preview, outside the persisted conversion plan. */
    public record ImportResult(BatchPlan plan, List<ScanIssue> issues, BatchRecipe defaultRecipe,
                               ContentDiscovery discovery) {
        public ImportResult {
            issues = List.copyOf(issues);
        }
    }

    public record ContentDiscovery(boolean enabled, Set<Path> recognized, int probesStarted,
                                   boolean limited, boolean unavailable) {
        private static final ContentDiscovery OFF = new ContentDiscovery(false, Set.of(), 0, false, false);

        public ContentDiscovery {
            recognized = Set.copyOf(recognized);
        }
    }
}
