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
import java.util.Map;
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
    private final PublishedOutputs publishedOutputs;

    public PlanAv1Batch(BatchFiles files) {
        this(files, ignored -> new VideoContentProbe.Observation(VideoContentProbe.Result.UNAVAILABLE, false));
    }

    public PlanAv1Batch(BatchFiles files, VideoContentProbe contentProbe) {
        this(files, contentProbe, ignored -> PublishedOutputs.EMPTY);
    }

    public PlanAv1Batch(BatchFiles files, VideoContentProbe contentProbe, PublishedOutputs publishedOutputs) {
        this.files = files;
        this.contentProbe = contentProbe;
        this.publishedOutputs = publishedOutputs;
    }

    public boolean isImportDirectory(Path input) throws IOException {
        return files.isImportDirectory(input);
    }

    public BatchPlan plan(BatchRequest request) throws IOException, InterruptedException {
        return plan(request, ignored -> {}).plan();
    }

    public ImportResult plan(BatchRequest request, Consumer<ScanProgress> onProgress) throws InterruptedException {
        return plan(request, Optional.empty(), onProgress);
    }

    /** Reuses completed discovery for the same draft scope. An empty inventory forces a fresh scan. */
    public ImportResult plan(BatchRequest request, Optional<DraftInventory> previous,
                             Consumer<ScanProgress> onProgress) throws InterruptedException {
        checkCancelled();
        Optional<Path> outputRoot = request.outputDirectory().map(PlanAv1Batch::absolute);
        var scope = discoveryScope(request, outputRoot);
        var reusable = previous.filter(inventory -> inventory.scope.equals(scope));
        var inventory = reusable.isPresent() ? reusable.orElseThrow() : discover(scope, onProgress);
        var plan = planDestinations(request, outputRoot, inventory, reusable.isPresent());
        Set<Path> confirmed = plan.entries().stream()
                .filter(entry -> entry.problem().filter(problem -> problem == Problem.SOURCE_CHANGED).isEmpty())
                .map(Entry::source).filter(inventory.verified.paths()::contains).collect(Collectors.toUnmodifiableSet());
        return new ImportResult(plan, inventory.issues, request.defaultRecipe(), inventory.discovery, inventory,
                confirmed, inventory.verified.historyPartial());
    }

    private DiscoveryScope discoveryScope(BatchRequest request, Optional<Path> outputRoot) throws InterruptedException {
        var folders = new ArrayList<ScannedFolder>();
        for (var folder : request.folders()) {
            checkCancelled();
            Path directory = absolute(folder.directory());
            folders.add(new ScannedFolder(directory, folder.recursive(),
                    files.scanOutputExclusion(directory, folder.recursive(), outputRoot)));
        }
        Set<Path> excluded = request.excludedSources().stream().map(PlanAv1Batch::absolute)
                .collect(Collectors.toUnmodifiableSet());
        return new DiscoveryScope(request.files().stream().map(PlanAv1Batch::absolute).toList(), List.copyOf(folders),
                excluded, request.contentSearch());
    }

    private DraftInventory discover(DiscoveryScope scope, Consumer<ScanProgress> onProgress) throws InterruptedException {
        var content = scope.contentSearch() ? Optional.of(new ContentSearch(contentProbe)) : Optional.<ContentSearch>empty();
        var sources = new ArrayList<Source>();
        for (Path source : scope.files()) {
            checkCancelled();
            if (!scope.excludedSources().contains(source)) {
                if (content.isPresent()) {
                    content.orElseThrow().inspect(source, true);
                }
                sources.add(new Source(source, Optional.empty()));
            }
        }
        var issues = new ArrayList<ScanIssue>();
        var imported = new ScanProgress(0, 0, 0);
        for (var folder : scope.folders()) {
            checkCancelled();
            Path directory = folder.directory();
            ScanProgress previous = imported;
            var scan = files.scan(directory, folder.recursive(), folder.excludedOutput().map(Set::of).orElseGet(Set::of),
                    progress -> onProgress.accept(previous.plus(progress)), path -> {
                        if (content.isEmpty()) {
                            return BatchFiles.hasVideoExtension(path);
                        }
                        Path source = absolute(path);
                        return !scope.excludedSources().contains(source) && content.orElseThrow().inspect(source, false);
                    });
            imported = previous.plus(scan.progress());
            issues.addAll(scan.issues());
            for (Path file : scan.sources()) {
                checkCancelled();
                Path source = absolute(file);
                sources.add(new Source(source, Optional.of(directory.relativize(source.getParent()))));
            }
        }
        var identities = new HashMap<Path, Optional<FileIdentity>>();
        var observed = new ArrayList<ObservedSource>();
        for (Source source : sources) {
            checkCancelled();
            if (!scope.excludedSources().contains(source.path())) {
                var identity = identities.computeIfAbsent(source.path(), this::readIdentity);
                observed.add(new ObservedSource(source, identity, content.flatMap(search -> search.problem(source.path()))));
            }
        }
        var verified = verifyPublishedOutputs(identities);
        return new DraftInventory(scope, observed, issues, content.map(ContentSearch::report).orElse(ContentDiscovery.OFF),
                verified);
    }

    private VerifiedOutputs verifyPublishedOutputs(Map<Path, Optional<FileIdentity>> identities) throws InterruptedException {
        var candidates = new HashMap<Path, List<Path>>();
        for (var entry : identities.entrySet()) {
            checkCancelled();
            if (entry.getValue().isPresent()) {
                Path path = entry.getKey();
                Path canonical = entry.getValue().orElseThrow().canonicalPath();
                candidates.computeIfAbsent(path, ignored -> new ArrayList<>()).add(path);
                if (!canonical.equals(path)) {
                    // A publication beside its source records the canonical path, including on Windows.
                    candidates.computeIfAbsent(canonical, ignored -> new ArrayList<>()).add(path);
                }
            }
        }
        if (candidates.isEmpty()) {
            return new VerifiedOutputs(Set.of(), false);
        }
        PublishedOutputs.Snapshot history;
        try {
            history = publishedOutputs.proofs(Set.copyOf(candidates.keySet()));
        } catch (IOException | SecurityException unavailable) {
            checkCancelled();
            return new VerifiedOutputs(Set.of(), true);
        }
        var expectedDigests = new HashMap<Path, Set<String>>();
        for (var proof : history.proofs()) {
            checkCancelled();
            for (Path path : candidates.getOrDefault(proof.destination(), List.of())) {
                if (identities.get(path).orElseThrow().sizeBytes() == proof.sizeBytes()) {
                    expectedDigests.computeIfAbsent(path, ignored -> new HashSet<>()).add(proof.sha256());
                }
            }
        }

        var confirmed = new HashSet<Path>();
        for (var candidate : expectedDigests.entrySet()) {
            checkCancelled();
            Path path = candidate.getKey();
            try {
                if (files.sourceFingerprint(path, identities.get(path).orElseThrow())
                        .filter(candidate.getValue()::contains).isPresent()) {
                    confirmed.add(path);
                }
            } catch (IOException | SecurityException | UnsupportedOperationException unavailable) {
                checkCancelled();
            }
        }
        return new VerifiedOutputs(Set.copyOf(confirmed), history.partial());
    }

    private BatchPlan planDestinations(BatchRequest request, Optional<Path> outputRoot, DraftInventory inventory,
                                       boolean recheckSources) throws InterruptedException {
        var entries = new ArrayList<Entry>();
        var distinctPaths = new HashSet<Path>();
        var distinctKeys = new HashSet<String>();
        var occurrences = new HashMap<Path, Integer>();
        var currentIdentities = new HashMap<Path, Optional<FileIdentity>>();
        boolean validSuffix = Av1OutputNaming.validSuffix(request.suffix());
        var template = request.nameTemplate().flatMap(Av1OutputNaming::template);
        for (ObservedSource observed : inventory.sources) {
            checkCancelled();
            Source source = observed.source();
            if (!request.excludedOccurrences().isEmpty()) {
                int ordinal = occurrences.merge(source.path(), 1, Integer::sum);
                if (request.excludedOccurrences().contains(new BatchRequest.InputOccurrence(source.path(), ordinal))) {
                    continue;
                }
            }
            var options = request.rowOptions().getOrDefault(source.path(), BatchRequest.RowOptions.INHERITED);
            var problem = observed.contentProblem();
            boolean verified = inventory.verified.paths().contains(source.path());
            if ((recheckSources || verified)
                    && !observed.identity().equals(currentIdentities.computeIfAbsent(source.path(), this::readIdentity))) {
                problem = Optional.of(Problem.SOURCE_CHANGED);
            }
            Entry entry = preview(source, observed.identity(), request, outputRoot, validSuffix, template, options,
                    entries.size() + 1, problem);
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
            if (entry.ready() && verified && request.excludedVerifiedOutputs().contains(source.path())) {
                entry = entry.withProblem(Problem.VERIFIED_OUTPUT_EXCLUDED);
            }
            entries.add(entry);
        }
        markDestinationConflicts(entries);
        checkCancelled();
        return new BatchPlan(entries);
    }

    private Entry preview(Source source, Optional<FileIdentity> sourceIdentity, BatchRequest request,
                          Optional<Path> outputRoot, boolean validSuffix, Optional<Av1OutputNaming.Template> batchTemplate,
                          BatchRequest.RowOptions options, int index, Optional<Problem> contentProblem) {
        if (contentProblem.filter(problem -> problem == Problem.SOURCE_CHANGED).isPresent()) {
            return blocked(source, sourceIdentity, Problem.SOURCE_CHANGED);
        }
        if (sourceIdentity.isEmpty()) {
            return blocked(source, sourceIdentity, Problem.SOURCE_UNAVAILABLE);
        }
        if (contentProblem.isPresent()) {
            return blocked(source, sourceIdentity, contentProblem.orElseThrow());
        }
        var rowSuffix = options.suffix();
        var rowTemplate = options.nameTemplate();
        var template = rowTemplate.isPresent() ? rowTemplate.flatMap(Av1OutputNaming::template) : batchTemplate;
        if (rowSuffix.isEmpty() && rowTemplate.or(request::nameTemplate).isPresent() && template.isEmpty()) {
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

    private record ObservedSource(Source source, Optional<FileIdentity> identity, Optional<Problem> contentProblem) {
    }

    private record VerifiedOutputs(Set<Path> paths, boolean historyPartial) {
    }

    private record ScannedFolder(Path directory, boolean recursive, Optional<Path> excludedOutput) {
    }

    private record DiscoveryScope(List<Path> files, List<ScannedFolder> folders, Set<Path> excludedSources,
                                  boolean contentSearch) {
    }

    /** The completed discovery for one open draft. It is never part of a saved batch. */
    public static final class DraftInventory {
        private final DiscoveryScope scope;
        private final List<ObservedSource> sources;
        private final List<ScanIssue> issues;
        private final ContentDiscovery discovery;
        private final VerifiedOutputs verified;

        private DraftInventory(DiscoveryScope scope, List<ObservedSource> sources, List<ScanIssue> issues,
                               ContentDiscovery discovery, VerifiedOutputs verified) {
            this.scope = scope;
            this.sources = List.copyOf(sources);
            this.issues = List.copyOf(issues);
            this.discovery = discovery;
            this.verified = verified;
        }
    }

    /** Keeps import diagnostics with the draft preview, outside the persisted conversion plan. */
    public record ImportResult(BatchPlan plan, List<ScanIssue> issues, BatchRecipe defaultRecipe,
                               ContentDiscovery discovery, DraftInventory inventory, Set<Path> verifiedOutputs,
                               boolean publicationHistoryPartial) {
        public ImportResult {
            issues = List.copyOf(issues);
            verifiedOutputs = Set.copyOf(verifiedOutputs);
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
