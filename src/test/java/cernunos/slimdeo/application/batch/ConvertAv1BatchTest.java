// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.conversion.Av1Encoder;
import cernunos.slimdeo.application.conversion.Av1Verifier;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.ConversionWorkspace;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.Staging;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.batch.FileIdentity;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConvertAv1BatchTest {
    @Test
    void checksToolsOnceAndProcessesOnlyReadyRowsInPlanOrder() {
        var fixture = new Fixture();
        Entry first = fixture.entry("first");
        Entry blocked = new Entry(first.source(), first.sourceIdentity(), first.outputRoot(), first.destination(),
                Optional.of(BatchPlan.Problem.DUPLICATE_SOURCE));
        Entry last = fixture.entry("last");

        fixture.runner().run(new BatchPlan(List.of(first, blocked, last)), 97, fixture.updates::add);

        assertEquals(1, fixture.toolChecks);
        assertEquals(List.of(first.source(), last.source()), fixture.published);
        assertEquals(List.of(0, 2), fixture.terminalUpdates().stream().map(Update::index).toList());
        assertTrue(fixture.terminalUpdates().stream().allMatch(update ->
                update.state() == State.PUBLISHED && update.result().orElseThrow().targetVmaf() == 97));
    }

    @Test
    void aReplacedSourceFailsBeforePreparingItsDestinationAndTheBatchContinues() {
        var fixture = new Fixture();
        Entry changed = fixture.entry("changed");
        Entry last = fixture.entry("last");
        fixture.identities.put(changed.source(), fixture.identity(changed.source(), 2_000));

        fixture.runner().run(new BatchPlan(List.of(changed, last)), 95, fixture.updates::add);

        assertEquals(List.of(last.destination().orElseThrow()), fixture.prepared);
        assertEquals(List.of(State.FAILED, State.PUBLISHED), fixture.terminalStates());
        var failure = assertInstanceOf(ConversionPreflightException.class,
                fixture.terminalUpdates().getFirst().error().orElseThrow());
        assertEquals(Reason.SOURCE_CHANGED, failure.reason());
    }

    @Test
    void anUnobservableWorkspaceIdentityFailsClosed() {
        var fixture = new Fixture();
        fixture.observeIdentity = ignored -> Optional.empty();
        var entry = fixture.entry("unknown");
        fixture.runner().run(new BatchPlan(List.of(entry)), 95, fixture.updates::add);
        assertEquals(List.of(State.FAILED), fixture.terminalStates());
        assertEquals(Reason.SOURCE_CHANGED, assertInstanceOf(ConversionPreflightException.class,
                fixture.terminalUpdates().getFirst().error().orElseThrow()).reason());
        assertTrue(fixture.published.isEmpty());
        assertEquals(List.of(entry.source()), fixture.closed);
    }

    @Test
    void replacementWithIdenticalSizeAndTimesButDifferentFileKeyFailsClosed() {
        var fixture = new Fixture();
        fixture.observeIdentity = identity -> Optional.of(new FileIdentity(identity.canonicalPath(),
                Optional.of("different-file-key"), identity.sizeBytes(), identity.lastModifiedAt(), identity.createdAt()));
        var entry = fixture.entry("replaced");
        fixture.runner().run(new BatchPlan(List.of(entry)), 95, fixture.updates::add);
        assertEquals(List.of(State.FAILED), fixture.terminalStates());
        assertEquals(Reason.SOURCE_CHANGED, assertInstanceOf(ConversionPreflightException.class,
                fixture.terminalUpdates().getFirst().error().orElseThrow()).reason());
        assertTrue(fixture.published.isEmpty());
        assertEquals(List.of(entry.source()), fixture.closed);
    }

    @Test
    void aMissingToolFailsAllReadyRowsWithoutPreparingAnOutput() {
        var fixture = new Fixture();
        var plan = new BatchPlan(List.of(fixture.entry("first"), fixture.entry("last")));
        fixture.toolsAvailable = false;

        fixture.runner().run(plan, 95, fixture.updates::add);

        assertEquals(1, fixture.toolChecks);
        assertTrue(fixture.prepared.isEmpty());
        assertTrue(fixture.published.isEmpty());
        assertEquals(List.of(State.FAILED, State.FAILED), fixture.terminalStates());
        for (Update update : fixture.terminalUpdates()) {
            var failure = assertInstanceOf(ConversionPreflightException.class, update.error().orElseThrow());
            assertEquals(Reason.FFMPEG_MISSING, failure.reason());
        }
    }

    @Test
    void stoppingDuringAConversionLeavesLaterRowsUnstarted() {
        var fixture = new Fixture();
        Entry first = fixture.entry("first");
        Entry last = fixture.entry("last");
        try {
            fixture.runner().run(new BatchPlan(List.of(first, last)), 95, update -> {
                fixture.updates.add(update);
                if (update.step().filter(step -> step == ConversionStage.VERIFYING).isPresent()) {
                    Thread.currentThread().interrupt();
                }
            });
        } finally {
            Thread.interrupted();
        }

        assertEquals(List.of(State.INTERRUPTED, State.NOT_RUN), fixture.terminalStates());
        assertEquals(List.of(first.destination().orElseThrow()), fixture.prepared);
        assertTrue(fixture.published.isEmpty());
        assertEquals(List.of(first.source()), fixture.closed);
    }

    @Test
    void stoppingAfterPublicationKeepsItsResultAndLeavesLaterRowsUnstarted() {
        var fixture = new Fixture();
        Entry first = fixture.entry("first");
        Entry last = fixture.entry("last");
        fixture.interruptAfterPublication = true;
        try {
            fixture.runner().run(new BatchPlan(List.of(first, last)), 95, fixture.updates::add);
        } finally {
            Thread.interrupted();
        }

        assertEquals(List.of(State.PUBLISHED, State.NOT_RUN), fixture.terminalStates());
        assertEquals(List.of(first.source()), fixture.published);
        assertEquals(List.of(first.destination().orElseThrow()), fixture.prepared);
    }

    @Test
    void refusesAnUnknownTargetBeforeTheBatchCanChangeAnyFile() {
        var fixture = new Fixture();
        var plan = new BatchPlan(List.of(fixture.entry("only")));

        assertThrows(IllegalArgumentException.class, () -> fixture.runner().run(plan, 96, fixture.updates::add));

        assertEquals(0, fixture.toolChecks);
        assertTrue(fixture.prepared.isEmpty());
        assertTrue(fixture.updates.isEmpty());
    }

    @Test
    void forwardsFingerprintMeasurementsDuringValidationAndThenReturnsToAnUnmeasuredStage() {
        var fixture = new Fixture();
        fixture.reportHashes = true;
        fixture.runner().run(new BatchPlan(List.of(fixture.entry("one"))), 95, fixture.updates::add);
        var measured = fixture.updates.stream().filter(update -> update.fingerprint().isPresent()).toList();
        assertEquals(1, measured.size());
        var update = measured.getFirst();
        assertEquals(ConversionStage.VALIDATING, update.step().orElseThrow());
        assertEquals(500, update.fingerprint().orElseThrow().bytesRead());
        assertEquals(0.5, update.progress().orElseThrow());
        var next = fixture.updates.get(fixture.updates.indexOf(update) + 1);
        assertEquals(ConversionStage.VALIDATING, next.step().orElseThrow());
        assertTrue(next.progress().isEmpty());
        assertEquals(List.of(State.PUBLISHED), fixture.terminalStates());
    }

    private static final class Fixture implements BatchFiles, Av1Encoder, Av1Verifier, ConversionWorkspace, Staging {
        private final Path outputRoot = Path.of("batch-output").toAbsolutePath();
        private final HashMap<Path, FileIdentity> identities = new HashMap<>();
        private final List<Update> updates = new ArrayList<>();
        private final List<Path> prepared = new ArrayList<>();
        private final List<Path> published = new ArrayList<>();
        private final List<Path> closed = new ArrayList<>();
        private int toolChecks;
        private boolean toolsAvailable = true;
        private boolean interruptAfterPublication;
        private boolean reportHashes;
        private Function<FileIdentity, Optional<FileIdentity>> observeIdentity = Optional::of;
        private Path currentSource;

        Entry entry(String name) {
            Path source = Path.of(name + ".mkv").toAbsolutePath();
            FileIdentity identity = identity(source, 1_000);
            identities.put(source, identity);
            return new Entry(source, Optional.of(identity), Optional.of(outputRoot),
                    Optional.of(outputRoot.resolve(name + "-av1.mkv")), Optional.empty());
        }

        FileIdentity identity(Path source, long size) {
            return new FileIdentity(source, Optional.empty(), size, Instant.EPOCH, Instant.EPOCH);
        }

        ConvertAv1Batch runner() {
            return new ConvertAv1Batch(new ConvertAv1(this, this, this, () -> {
                toolChecks++;
                var version = toolsAvailable ? Optional.of("8.1.4") : Optional.<String>empty();
                return new EncodingToolStatus(version, version, toolsAvailable, toolsAvailable);
            }), this);
        }

        List<Update> terminalUpdates() {
            return updates.stream().filter(update -> update.state() != State.RUNNING).toList();
        }

        List<State> terminalStates() {
            return terminalUpdates().stream().map(Update::state).toList();
        }

        @Override
        public ScanResult scan(Path directory, boolean recursive, Set<Path> excludedOutputRoots,
                               Consumer<ScanProgress> onProgress, CandidateSelector selector) {
            throw new AssertionError("Running a frozen plan must not scan for more files");
        }

        @Override
        public boolean isImportDirectory(Path input) {
            throw new AssertionError("Running a frozen plan must not inspect new imports");
        }

        @Override
        public Optional<FileIdentity> sourceIdentity(Path source) {
            return Optional.ofNullable(identities.get(source));
        }

        @Override
        public String sha256(Path file, Consumer<cernunos.slimdeo.application.files.ReadProgress> progress) {
            throw new AssertionError("The session-only runner does not journal fingerprints");
        }

        @Override
        public OutputStatus inspectOutput(Path root, Path destination) {
            throw new AssertionError("Preparing the destination rechecks availability");
        }

        @Override
        public PublishedOutputStatus inspectPublishedOutput(Path root, Path destination, String expectedSha256,
                                                           long expectedBytes, Consumer<ReadProgress> read) {
            throw new AssertionError("The session-only runner does not restore published outputs");
        }

        @Override
        public void prepareOutput(Path root, Path destination) {
            assertEquals(outputRoot, root);
            prepared.add(destination);
        }

        @Override
        public Staging open(Path source, Path destination) {
            currentSource = source;
            return this;
        }

        @Override
        public Staging open(Path source, Path destination, Consumer<ReadProgress> progress) {
            if (reportHashes) {
                progress.accept(new ReadProgress(500, 1000, Duration.ofSeconds(1)));
            }
            return open(source, destination);
        }

        @Override
        public BigDecimal sampleScore(Path source, Duration duration, Path directory, int crf) {
            return BigDecimal.valueOf(99);
        }

        @Override
        public void encode(Path source, Path candidate, int crf) {
        }

        @Override
        public Duration validateSource(Path source, Path workDirectory) {
            return Duration.ofSeconds(2);
        }

        @Override
        public PublicationEvidence verify(Path source, Path candidate, Path directory) {
            var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
            for (MediaCheck check : MediaCheck.values()) {
                checks.put(check, CheckResult.PASSED);
            }
            var measurement = new VmafMeasurement("vmaf", "0.6.1", BigDecimal.valueOf(99), Coverage.FULL_FILE,
                    OptionalLong.of(50));
            var chroma = new ChromaMeasurement(50, BigDecimal.valueOf(42), BigDecimal.valueOf(42));
            return new PublicationEvidence(1_000, 800, Optional.of(measurement), checks, Optional.empty(),
                    OptionalLong.of(50), Optional.of(chroma));
        }

        @Override
        public Optional<FileIdentity> observedSourceIdentity() {
            return observeIdentity.apply(identities.get(currentSource));
        }

        @Override
        public Path directory() {
            return outputRoot.resolve("work");
        }

        @Override
        public void checkSource() {
        }

        @Override
        public CandidateFingerprint fingerprintCandidate(Path candidate, Consumer<ReadProgress> progress) {
            return new CandidateFingerprint(identity(candidate, 800), "12".repeat(32));
        }

        @Override
        public void publish(CandidateFingerprint candidate) {
            published.add(currentSource);
            if (interruptAfterPublication) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void discard(Path candidate) {
            throw new AssertionError("The first candidate qualifies");
        }

        @Override
        public void close() {
            closed.add(currentSource);
        }
    }
}
