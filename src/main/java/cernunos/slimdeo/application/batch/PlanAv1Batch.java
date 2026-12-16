// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.files.BatchFiles.ScanIssue;
import cernunos.slimdeo.application.files.BatchFiles.ScanProgress;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.batch.RunPreparation.Phase;
import cernunos.slimdeo.domain.batch.Av1OutputNaming;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.batch.FileIdentity;
import cernunos.slimdeo.domain.conversion.BatchRecipe;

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
        return planObserved(request, previous, observation -> observation.discovery().ifPresent(progress -> {
            if (progress instanceof DiscoveryProgress.Scan scan) {
                onProgress.accept(scan.counts());
            }
        }));
    }

    /** Observes preparation without changing eligibility, inventory reuse or destination decisions. */
    public ImportResult planObserved(BatchRequest request, Optional<DraftInventory> previous,
                                     Consumer<RunPreparation> observations) throws InterruptedException {
        checkCancelled();
        observations.accept(new RunPreparation(Phase.DISCOVERY_SELECTION));
        Optional<Path> outputRoot = request.outputDirectory().map(PlanAv1Batch::absolute);
        var scope = discoveryScope(request, outputRoot);
        var reusable = previous.filter(inventory -> inventory.scope.equals(scope));
        var inventory = reusable.isPresent() ? reusable.orElseThrow() : discover(scope, observations);
        var plan = planDestinations(request, outputRoot, inventory, reusable.isPresent(), observations);
        Set<Path> confirmed = plan.entries().stream()
                .filter(entry -> entry.problem().filter(PlanAv1Batch::takesPrecedenceOverMissingIdentity).isEmpty())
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

    private DraftInventory discover(DiscoveryScope scope, Consumer<RunPreparation> observations) throws InterruptedException {
        var content = scope.contentSearch() ? Optional.of(new ContentSearch(contentProbe)) : Optional.<ContentSearch>empty();
        var sources = new ArrayList<Source>();
        var issues = new ArrayList<ScanIssue>();
        discoverSelected(scope, content, sources, observations);
        discoverFolders(scope, content, sources, issues, observations);
        var identities = new HashMap<Path, SourceReading>();
        var observed = new ArrayList<ObservedSource>();
        var counter = new DiscoveryCounter(Phase.DISCOVERY_IDENTITIES, sources.size(), observations);
        for (Source source : sources) {
            checkCancelled();
            if (!scope.excludedSources().contains(source.path())) {
                var reading = identities.computeIfAbsent(source.path(), this::readSource);
                var problem = reading.problem().or(() -> content.flatMap(search -> search.problem(source.path())));
                observed.add(new ObservedSource(source, reading.identity(), problem));
            }
            counter.advance();
        }
        var verified = verifyPublishedOutputs(identities, observations);
        return new DraftInventory(scope, observed, issues, content.map(ContentSearch::report).orElse(ContentDiscovery.OFF),
                verified);
    }

    private static void discoverSelected(DiscoveryScope scope, Optional<ContentSearch> content, List<Source> sources,
                                         Consumer<RunPreparation> observations) throws InterruptedException {
        var counter = new DiscoveryCounter(Phase.DISCOVERY_SELECTION, scope.files().size(), observations);
        for (Path source : scope.files()) {
            checkCancelled();
            if (!scope.excludedSources().contains(source)) {
                if (content.isPresent()) {
                    content.orElseThrow().inspect(source, true);
                }
                sources.add(new Source(source, Optional.empty()));
            }
            counter.advance();
        }
    }

    private void discoverFolders(DiscoveryScope scope, Optional<ContentSearch> content, List<Source> sources,
                                 List<ScanIssue> issues, Consumer<RunPreparation> observations) throws InterruptedException {
        var phase = new RunPreparation(scope.contentSearch() ? Phase.DISCOVERY_CONTENT : Phase.DISCOVERY_SCAN);
        var imported = new ScanProgress(0, 0, 0);
        for (var folder : scope.folders()) {
            checkCancelled();
            Path directory = folder.directory();
            ScanProgress previous = imported;
            observations.accept(phase.discovering(new DiscoveryProgress.Scan(previous)));
            var scan = files.scan(directory, folder.recursive(), folder.excludedOutput().map(Set::of).orElseGet(Set::of),
                    progress -> observations.accept(phase.discovering(new DiscoveryProgress.Scan(previous.plus(progress)))), path -> {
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
    }

    private VerifiedOutputs verifyPublishedOutputs(Map<Path, SourceReading> identities,
                                                   Consumer<RunPreparation> observations) throws InterruptedException {
        var phase = new RunPreparation(Phase.DISCOVERY_PROOFS);
        observations.accept(phase);
        var candidates = new HashMap<Path, List<Path>>();
        for (var entry : identities.entrySet()) {
            checkCancelled();
            if (entry.getValue().identity().isPresent()) {
                Path path = entry.getKey();
                Path canonical = entry.getValue().identity().orElseThrow().canonicalPath();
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
                if (identities.get(path).identity().orElseThrow().sizeBytes() == proof.sizeBytes()) {
                    expectedDigests.computeIfAbsent(path, ignored -> new HashSet<>()).add(proof.sha256());
                }
            }
        }

        var confirmed = new HashSet<Path>();
        for (var candidate : expectedDigests.entrySet()) {
            checkCancelled();
            Path path = candidate.getKey();
            try {
                observations.accept(phase);
                if (files.sourceFingerprint(path, identities.get(path).identity().orElseThrow(),
                        read -> observations.accept(phase.reading(read.withPurpose(ReadProgress.Purpose.OUTPUT))))
                        .filter(candidate.getValue()::contains).isPresent()) {
                    confirmed.add(path);
                }
            } catch (IOException | SecurityException | UnsupportedOperationException unavailable) {
                checkCancelled();
            } finally {
                observations.accept(phase);
            }
        }
        return new VerifiedOutputs(Set.copyOf(confirmed), history.partial());
    }

    private BatchPlan planDestinations(BatchRequest request, Optional<Path> outputRoot, DraftInventory inventory,
                                       boolean recheckSources, Consumer<RunPreparation> observations) throws InterruptedException {
        var counter = new DiscoveryCounter(Phase.DISCOVERY_DESTINATIONS, inventory.sources.size(), observations);
        var entries = new ArrayList<Entry>();
        var distinctPaths = new HashSet<Path>();
        var distinctKeys = new HashSet<String>();
        var occurrences = new HashMap<Path, Integer>();
        var currentIdentities = new HashMap<Path, SourceReading>();
        boolean validSuffix = Av1OutputNaming.validSuffix(request.suffix());
        var template = request.nameTemplate().flatMap(Av1OutputNaming::template);
        for (ObservedSource observed : inventory.sources) {
            checkCancelled();
            Source source = observed.source();
            if (!request.excludedOccurrences().isEmpty()) {
                int ordinal = occurrences.merge(source.path(), 1, Integer::sum);
                if (request.excludedOccurrences().contains(new BatchRequest.InputOccurrence(source.path(), ordinal))) {
                    counter.advance();
                    continue;
                }
            }
            var options = request.rowOptions().getOrDefault(source.path(), BatchRequest.RowOptions.INHERITED);
            boolean verified = inventory.verified.paths().contains(source.path());
            var problem = recheckSources || verified
                    ? currentIdentities.computeIfAbsent(source.path(), this::readSource).problemFor(observed)
                    : observed.contentProblem();
            Entry entry = preview(source, observed.identity(), request, outputRoot, validSuffix, template, options,
                    entries.size() + 1, problem);
            if (!options.isInherited()) {
                entry = entry.withRecipe(options.resolveRecipe(request.defaultRecipe()));
            }
            entry = markDuplicate(entry, distinctPaths, distinctKeys, problem);
            if (entry.ready() && verified && request.excludedVerifiedOutputs().contains(source.path())) {
                entry = entry.withProblem(Problem.VERIFIED_OUTPUT_EXCLUDED);
            }
            entries.add(entry);
            counter.advance();
        }
        observations.accept(new RunPreparation(Phase.DISCOVERY_DESTINATIONS));
        BatchPlan planned = BatchPlan.resolveDestinations(entries);
        checkCancelled();
        return planned;
    }

    private static Entry markDuplicate(Entry entry, Set<Path> distinctPaths, Set<String> distinctKeys,
                                       Optional<Problem> problem) {
        if (entry.sourceIdentity().isEmpty()) {
            return entry;
        }
        FileIdentity identity = entry.sourceIdentity().orElseThrow();
        boolean newPath = distinctPaths.add(identity.canonicalPath());
        boolean newFile = identity.fileKey().map(distinctKeys::add).orElse(true);
        return (!newPath || !newFile) && problem.isEmpty() ? entry.withProblem(Problem.DUPLICATE_SOURCE) : entry;
    }

    private Entry preview(Source source, Optional<FileIdentity> sourceIdentity, BatchRequest request,
                          Optional<Path> outputRoot, boolean validSuffix, Optional<Av1OutputNaming.Template> batchTemplate,
                          BatchRequest.RowOptions options, int index, Optional<Problem> contentProblem) {
        var sourceProblem = contentProblem.filter(PlanAv1Batch::takesPrecedenceOverMissingIdentity);
        if (sourceProblem.isPresent()) {
            return blocked(source, sourceIdentity, sourceProblem.orElseThrow());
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

    private static boolean takesPrecedenceOverMissingIdentity(Problem problem) {
        return problem == Problem.SOURCE_CHANGED || problem == Problem.SOURCE_DOWNLOAD_REQUIRED;
    }

    private SourceReading readSource(Path source) {
        try {
            return new SourceReading(files.sourceIdentity(source), Optional.empty());
        } catch (IOException failure) {
            return failure instanceof ConversionPreflightException preflight
                    && preflight.reason() == ConversionPreflightException.Reason.SOURCE_DOWNLOAD_REQUIRED
                    ? SourceReading.DOWNLOAD_REQUIRED : SourceReading.UNAVAILABLE;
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

    private record SourceReading(Optional<FileIdentity> identity, Optional<Problem> problem) {
        private static final SourceReading UNAVAILABLE = new SourceReading(Optional.empty(), Optional.empty());
        private static final SourceReading DOWNLOAD_REQUIRED =
                new SourceReading(Optional.empty(), Optional.of(Problem.SOURCE_DOWNLOAD_REQUIRED));

        private Optional<Problem> problemFor(ObservedSource observed) {
            return problem.or(() -> observed.identity().equals(identity) ? observed.contentProblem() : Optional.of(Problem.SOURCE_CHANGED));
        }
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
}
