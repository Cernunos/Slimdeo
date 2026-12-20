// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongConsumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.Av1Encoder;
import cernunos.slimdeo.application.conversion.Av1Verifier;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.CandidateFingerprint;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.Staging;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.DetectedTrack;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.conversion.EncodingToolsProbe;
import cernunos.slimdeo.application.conversion.PassagePreview;
import cernunos.slimdeo.application.conversion.SelectLut;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.application.files.ReadProgress;
import java.util.function.Consumer;
import cernunos.slimdeo.application.inspection.MediaDiagnostic.Field;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.application.power.KeepAwake;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchQueue.Move;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PassageQuality;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.files.LocalBatchStore;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class DurableAv1BatchTest {
    @TempDir
    Path directory;

    @Test
    void learnsFromCompletedConversionsInTheSameBatchAndAfterRestart() throws Exception {
        Path first = Files.writeString(directory.resolve("first.mp4"), "a".repeat(178));
        Path second = Files.writeString(directory.resolve("second.mp4"), "b".repeat(178));
        Path harder = Files.writeString(directory.resolve("harder.mp4"), "c".repeat(178));
        var files = new LocalBatchFiles();
        var planner = new PlanAv1Batch(files);
        var state = directory.resolve("local-state");
        var firstEncoder = new LearningEncoder();
        var firstPlan = planner.plan(new BatchRequest(List.of(first, second), List.of(), Optional.empty(), false, "-av1"));
        var controller = learningController(firstEncoder, files, state);

        controller.start(firstPlan, 95, update -> { });

        assertEquals(List.of("first.mp4"), firstEncoder.sampled);
        assertEquals(List.of(15, 10, 12, 12), firstEncoder.encoded);
        assertEquals(List.of(12, 12), controller.restore().orElseThrow().updates().stream()
                .map(update -> update.result().orElseThrow().crf()).toList());

        var nextEncoder = new LearningEncoder();
        var restarted = learningController(nextEncoder, files, state);
        var nextPlan = planner.plan(new BatchRequest(List.of(harder), List.of(), Optional.empty(), false, "-av1"));
        restarted.start(nextPlan, 95, update -> { });

        assertTrue(nextEncoder.sampled.isEmpty());
        assertEquals(List.of(12, 10, 11), nextEncoder.encoded);
        var result = restarted.restore().orElseThrow().updates().getFirst();
        assertEquals(State.PUBLISHED, result.state());
        assertEquals(11, result.result().orElseThrow().crf());
        assertEquals(136, Files.size(result.result().orElseThrow().destination()));
        assertEquals("a".repeat(178), Files.readString(first));
        assertEquals("b".repeat(178), Files.readString(second));
        assertEquals("c".repeat(178), Files.readString(harder));
    }

    @Test
    void replacementAfterPlanValidationCannotAcquireTheApprovedRowsProof() throws Exception {
        var fixture = new Fixture();
        var original = directory.resolve("held-original.mkv");
        var workspace = new LocalConversionWorkspace();
        var converter = new ConvertAv1(fixture.encoder, new Verifier(), (input, destination) -> {
            // The batch has already accepted the plan identity and prepared the destination.
            Files.move(input, original);
            Files.writeString(input, "external replacement bytes");
            return workspace.open(input, destination);
        }, Fixture::completeTools);
        var store = new LocalBatchStore(fixture.storeDirectory);
        var controller = new DurableAv1Batch(new ConvertAv1Batch(converter, fixture.files), fixture.files,
                path -> new VideoInfo("ffv1", 320, 180, "yuv420p", Optional.of(Duration.ofSeconds(2)), Files.size(path)),
                store);
        var updates = new ArrayList<Update>();
        controller.start(fixture.plan, 95, updates::add);

        var terminal = updates.getLast();
        assertEquals(State.FAILED, terminal.state());
        assertEquals(ConversionPreflightException.Reason.SOURCE_CHANGED,
                assertInstanceOf(ConversionPreflightException.class, terminal.error().orElseThrow()).reason());
        assertEquals(0, fixture.encoder.encodes);
        assertFalse(Files.exists(fixture.output));
        assertEquals("original bytes", Files.readString(original));
        assertEquals("external replacement bytes", Files.readString(fixture.source));
        try (var locked = store.open()) {
            var row = locked.load().orElseThrow().rows().getFirst();
            assertEquals(Phase.FAILED, row.phase());
            assertTrue(row.sourceSha256().isEmpty());
            assertTrue(row.outputSha256().isEmpty());
        }
        try (var paths = Files.list(directory)) {
            assertFalse(paths.anyMatch(path -> path.getFileName().toString().startsWith(".slimdeo-")));
        }
    }

    @Test
    void changedCandidateBytesWithRestoredTimestampCannotAcquireTheVerifiedProof() throws Exception {
        var fixture = new Fixture();
        var verifier = new Verifier() {
            @Override
            public PublicationEvidence verify(Path source, Path candidate, Path workDirectory) throws IOException {
                var quality = super.verify(source, candidate, workDirectory);
                changeCandidateBytesAndRestoreTimestamp(candidate);
                return quality;
            }
        };
        var controller = fixture.controller(Cut.NONE, Fixture::completeTools, verifier);
        var updates = new ArrayList<Update>();

        controller.start(fixture.plan, 95, updates::add);

        fixture.assertCandidateRefused(updates.getLast());
    }

    @Test
    void changedCandidateBytesDuringTheFinalSourceReadCannotUseThePreparedProof() throws Exception {
        var fixture = new Fixture();
        var controller = fixture.controller(Cut.NONE);
        var updates = new ArrayList<Update>();

        controller.start(fixture.plan, 95, update -> {
            updates.add(update);
            if (update.step().filter(ConversionStage.PUBLISHING::equals).isPresent()
                    && update.fingerprint().filter(read -> read.purpose() == ReadProgress.Purpose.SOURCE
                            && read.bytesRead() == 0).isPresent()) {
                assertDoesNotThrow(() -> {
                    Path candidate = fixture.encoder.candidate;
                    fixture.assertPreparedProof(candidate);
                    changeCandidateBytesAndRestoreTimestamp(candidate);
                });
            }
        });

        fixture.assertCandidateRefused(updates.getLast());
    }

    private static void changeCandidateBytesAndRestoreTimestamp(Path candidate) throws IOException {
        assertEquals("verified", Files.readString(candidate));
        var verifiedSize = Files.size(candidate);
        var originalTime = Files.getLastModifiedTime(candidate);
        Files.writeString(candidate, "tampered");
        Files.setLastModifiedTime(candidate, originalTime);
        assertEquals(verifiedSize, Files.size(candidate));
        assertEquals(originalTime, Files.getLastModifiedTime(candidate));
    }

    @Test
    void replacementAfterThePreparedProofCannotBePublished() throws Exception {
        var fixture = new Fixture();
        var controller = fixture.controller(Cut.REPLACE_BEFORE_LINK);
        var updates = new ArrayList<Update>();

        controller.start(fixture.plan, 95, updates::add);

        fixture.assertCandidateRefused(updates.getLast());
    }

    @Test
    void resumeReconcilesTheExistingPublicationWithRunLevelReadObservations() throws Exception {
        var fixture = new Fixture();
        assertThrows(StopProcess.class, () -> fixture.controller(Cut.AFTER_LINK).start(fixture.plan, 95, update -> { }));
        var store = new LocalBatchStore(fixture.storeDirectory);
        UUID id;
        try (var locked = store.open()) {
            id = locked.load().orElseThrow().id();
        }
        var preparations = new ArrayList<RunPreparation>();
        fixture.controller(Cut.NONE).resume(id, update -> { }, new BatchRunControl(order -> { }, preparations::add));
        assertTrue(preparations.stream().anyMatch(value -> value.phase() == RunPreparation.Phase.RECOVER_WORKSPACE));
        assertTrue(preparations.stream().flatMap(value -> value.read().stream()).anyMatch(value ->
                value.purpose() == ReadProgress.Purpose.OUTPUT && value.bytesRead() == 8));
        assertEquals(1, fixture.encoder.encodes);
        assertEquals("verified", Files.readString(fixture.output));
        assertTrue(Files.readString(store.executionCheckpointPath()).contains("\"read_purpose\": \"OUTPUT\""));
    }

    @Test
    void startupObservesSavedOutputProofWithoutReplacingTheConversionCheckpoint() throws Exception {
        var fixture = new Fixture();
        var controller = fixture.controller(Cut.NONE);
        controller.start(fixture.plan, 95, update -> { });
        var checkpoint = Files.readString(controller.executionCheckpointPath());
        var preparations = new ArrayList<RunPreparation>();
        var restored = controller.restore(preparations::add).orElseThrow();

        assertEquals(RunPreparation.Phase.RECOVER_WORKSPACE, preparations.getFirst().phase());
        assertTrue(preparations.stream().anyMatch(value -> value.phase() == RunPreparation.Phase.RECOVER_QUEUE));
        assertTrue(preparations.stream().flatMap(value -> value.read().stream()).anyMatch(value ->
                value.purpose() == ReadProgress.Purpose.OUTPUT && value.bytesRead() == 8));
        assertTrue(preparations.getLast().read().isEmpty(), "Completed output read must not remain active");
        assertEquals(State.PUBLISHED, restored.updates().getFirst().state());
        assertEquals(PublishedOutputStatus.MATCHES, restored.updates().getFirst().outputStatus().orElseThrow());
        assertEquals(checkpoint, Files.readString(controller.executionCheckpointPath()));
        assertEquals(1, fixture.encoder.encodes);
        assertEquals("original bytes", Files.readString(fixture.source));
        assertEquals("verified", Files.readString(fixture.output));
    }

    @Test
    void startupReportsStoreUnavailableAndCanBeRetriedWithoutLosingEvidence() throws Exception {
        var fixture = new Fixture();
        var controller = fixture.controller(Cut.NONE);
        controller.start(fixture.plan, 95, update -> { });
        var checkpoint = Files.readString(controller.executionCheckpointPath());
        var preparations = new ArrayList<RunPreparation>();
        try (var locked = new LocalBatchStore(fixture.storeDirectory).open()) {
            var failure = assertThrows(BatchStoreException.class, () -> controller.restore(preparations::add));
            assertEquals(BatchStoreException.Reason.IN_USE, failure.reason());
        }
        assertEquals(RunPreparation.Phase.RECOVER_WORKSPACE, preparations.getFirst().phase());
        assertEquals(checkpoint, Files.readString(controller.executionCheckpointPath()));
        assertEquals(State.PUBLISHED, controller.restore().orElseThrow().updates().getFirst().state());
        assertEquals(1, fixture.encoder.encodes);
    }

    @Test
    void startupWithoutASavedBatchDoesNotCreateConversionEvidence() throws Exception {
        var fixture = new Fixture();
        var controller = fixture.controller(Cut.NONE);
        var preparations = new ArrayList<RunPreparation>();
        assertTrue(controller.restore(preparations::add).isEmpty());
        assertEquals(List.of(RunPreparation.Phase.RECOVER_WORKSPACE),
                preparations.stream().map(RunPreparation::phase).toList());
        assertFalse(Files.exists(controller.executionCheckpointPath()));
        assertEquals(0, fixture.encoder.encodes);
    }

    @Test
    void observesTheCandidateAndSourceEvidenceWithoutChangingPublication() throws Exception {
        var fixture = new Fixture();
        var updates = new ArrayList<Update>();
        var controller = fixture.controller(Cut.NONE);
        controller.start(fixture.plan, 95, updates::add);
        var completed = updates.stream()
                .filter(update -> update.step().filter(step -> step == ConversionStage.VERIFYING
                        || step == ConversionStage.PUBLISHING).isPresent())
                .filter(update -> update.fingerprint().filter(read -> read.fraction().orElse(0) == 1).isPresent())
                .toList();
        assertEquals(List.of(ConversionStage.VERIFYING, ConversionStage.PUBLISHING,
                        ConversionStage.PUBLISHING, ConversionStage.PUBLISHING),
                completed.stream().map(update -> update.step().orElseThrow()).toList());
        var reads = completed.stream().map(update -> update.fingerprint().orElseThrow()).toList();
        assertEquals(List.of(ReadProgress.Purpose.CANDIDATE, ReadProgress.Purpose.CANDIDATE,
                        ReadProgress.Purpose.SOURCE, ReadProgress.Purpose.CANDIDATE),
                reads.stream().map(ReadProgress::purpose).toList());
        assertEquals(List.of(8L, 8L, 14L, 8L), reads.stream().map(ReadProgress::bytesRead).toList());
        var live = updates.getLast().result().orElseThrow();
        var proof = live.publicationReceipt().orElseThrow();
        assertEquals(Coverage.FULL_FILE, proof.coverage());
        assertEquals(50, proof.expectedFrames());
        assertEquals(proof.expectedFrames(), proof.measuredFrames());
        var restored = controller.restore().orElseThrow();
        assertEquals(live, restored.updates().getFirst().result().orElseThrow());
        assertEquals(1, restored.outcome().overall().quality().proofComplete());
        assertEquals("verified", Files.readString(fixture.output));
        assertEquals("original bytes", Files.readString(fixture.source));
    }

    @Test
    void finishesTheCurrentVideoAndPersistsTheWaitingOrderBeforeReopening() throws Exception {
        var fixture = new Fixture();
        var plan = fixture.threeVideos();
        var controller = fixture.controller(Cut.NONE);
        var orders = new ArrayList<List<Integer>>();
        var control = new BatchRunControl(orders::add);
        var acquired = new AtomicInteger();
        var active = new AtomicInteger();
        var inhibitor = new KeepAwake(reason -> {
            acquired.incrementAndGet();
            assertEquals(1, active.incrementAndGet());
            return Optional.of(active::decrementAndGet);
        });
        inhibitor.during(true, "Slimdeo", () -> {
            controller.start(plan, 97, AudioMode.COPY, VideoTreatment.PRESERVE, update -> {
                if (update.index() == 0 && update.step().orElse(null) == ConversionStage.VERIFYING) {
                    control.movePending(0, Move.LATER);
                    control.movePending(2, Move.EARLIER);
                    control.finishAfterCurrent();
                    assertEquals(1, active.get());
                }
            }, control);
            return null;
        }, state -> { });

        assertEquals(List.of(List.of(0, 1, 2), List.of(0, 2, 1)), orders);
        assertEquals(0, active.get());
        var reopened = fixture.controller(Cut.NONE);
        var paused = reopened.restore().orElseThrow();
        assertEquals(1, acquired.get());
        assertEquals(List.of(State.PUBLISHED, State.NOT_RUN, State.NOT_RUN),
                paused.updates().stream().map(Update::state).toList());
        assertEquals(List.of(0, 2, 1), paused.executionOrder());
        assertEquals(plan, paused.plan());
        assertTrue(paused.resumable());
        assertTrue(Files.readString(reopened.executionCheckpointPath()).contains("\"status\": \"PAUSED\""));
        assertEquals("verified", Files.readString(plan.entries().getFirst().destination().orElseThrow()));

        var started = new ArrayList<Integer>();
        inhibitor.during(true, "Slimdeo", () -> {
            reopened.resume(paused.id(), update -> {
                if (update.step().orElse(null) == ConversionStage.VALIDATING) {
                    assertEquals(1, active.get());
                    started.add(update.index());
                }
            });
            return null;
        }, state -> { });
        assertEquals(2, acquired.get());
        assertEquals(0, active.get());
        var completed = reopened.restore().orElseThrow();
        assertEquals(List.of(2, 1), started);
        assertEquals(paused.rowIds(), completed.rowIds());
        assertFalse(completed.resumable());
        var diagnostic = Files.readString(reopened.executionCheckpointPath());
        assertTrue(diagnostic.contains("\"status\": \"COMPLETE\""));
        assertTrue(diagnostic.contains("\"resolved_this_run\": 2"));
        assertFalse(diagnostic.contains("été.mkv"));
        for (var entry : plan.entries()) {
            assertEquals("original bytes", Files.readString(entry.source()));
            assertEquals("verified", Files.readString(entry.destination().orElseThrow()));
        }
    }

    @Test
    void movesWaitingRowsDuringAConversionAndKeepsEachRowsApprovedRecipe() throws Exception {
        var fixture = new Fixture();
        var initial = fixture.threeVideos();
        var entries = new ArrayList<>(initial.entries());
        var third = entries.get(2);
        Path lut = Files.writeString(directory.resolve("rendu ligne trois.cube"), "approved LUT bytes");
        var override = new BatchRecipe(95, AudioMode.FLAC, SelectLut.fromFile(lut, fixture.files));
        entries.set(2, new BatchPlan.Entry(third.source(), third.sourceIdentity(), third.outputRoot(),
                third.destination(), third.problem(), Optional.of(override)));
        var plan = new BatchPlan(entries);
        var controller = fixture.controller(Cut.NONE);
        var control = new BatchRunControl(order -> { });
        var published = new ArrayList<Integer>();
        controller.start(plan, 97, AudioMode.COPY, VideoTreatment.PRESERVE, update -> {
            if (update.index() == 0 && update.step().orElse(null) == ConversionStage.VERIFYING) {
                control.movePending(2, Move.EARLIER);
            }
            if (update.state() == State.PUBLISHED) {
                published.add(update.index());
            }
        }, control);

        var saved = fixture.controller(Cut.NONE).restore().orElseThrow();
        assertEquals(List.of(0, 2, 1), published);
        assertEquals(List.of(0, 2, 1), saved.executionOrder());
        assertEquals(plan, saved.plan());
        assertEquals(List.of(97, 97, 95), saved.updates().stream()
                .map(update -> update.result().orElseThrow().targetVmaf()).toList());
        var recipes = saved.updates().stream().map(update -> update.result().orElseThrow()
                .publicationReceipt().orElseThrow().recipe()).toList();
        assertEquals(List.of(AudioMode.COPY, AudioMode.COPY, AudioMode.FLAC),
                recipes.stream().map(recipe -> recipe.audioMode()).toList());
        assertEquals(List.of(false, false, true), recipes.stream().map(recipe -> recipe.lutApplied()).toList());
        assertEquals(List.of(AudioMode.COPY, AudioMode.FLAC, AudioMode.COPY), fixture.encoder.audioModes);
        assertEquals(List.of(VideoTreatment.PRESERVE, override.videoTreatment(), VideoTreatment.PRESERVE),
                fixture.encoder.treatments);
        var reason = assertThrows(ConversionPreflightException.class,
                () -> controller.comparePublished(saved.id(), saved.rowIds().get(2), (input, output, report, position) -> {
                    throw new AssertionError("This row applied a LUT despite the batch default");
                }, PassagePreview.Position.MIDDLE));
        assertEquals(ConversionPreflightException.Reason.PREVIEW_LUT_UNAVAILABLE, reason.reason());
        Files.delete(third.destination().orElseThrow());
        var retry = controller.prepareRetry(saved.id(), List.of(saved.rowIds().get(2)));
        assertEquals(override, retry.recipes().get(third.source()));
    }

    @Test
    void immediateInterruptionStillStopsTheCurrentRowAfterAGracefulStopWasRequested() throws Exception {
        var fixture = new Fixture();
        var plan = fixture.threeVideos();
        var controller = fixture.controller(Cut.NONE);
        var control = new BatchRunControl(order -> { });
        try {
            controller.start(plan, 97, AudioMode.COPY, VideoTreatment.PRESERVE, update -> {
                if (update.step().orElse(null) == ConversionStage.VERIFYING) {
                    control.finishAfterCurrent();
                    control.finishAfterCurrent();
                    Thread.currentThread().interrupt();
                }
            }, control);
        } finally {
            Thread.interrupted();
        }
        var saved = controller.restore().orElseThrow();
        assertTrue(saved.resumable());
        assertEquals(List.of(State.INTERRUPTED, State.NOT_RUN, State.NOT_RUN),
                saved.updates().stream().map(Update::state).toList());
        for (var entry : plan.entries()) {
            assertEquals("original bytes", Files.readString(entry.source()));
            assertFalse(Files.exists(entry.destination().orElseThrow()));
        }
    }

    @Test
    void resumesTheBatchAfterAnInterruptedCandidateFlushWithoutReplacingAnOccupiedDestination() throws Exception {
        var fixture = new Fixture();
        var plan = fixture.threeVideos();
        var firstRun = fixture.controller(Cut.INTERRUPT_FLUSH);
        var updates = new ArrayList<Update>();
        try {
            firstRun.start(plan, 97, updates::add);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        assertEquals(List.of(State.INTERRUPTED, State.NOT_RUN, State.NOT_RUN), updates.stream()
                .map(Update::state).filter(state -> state != State.RUNNING).toList());
        assertFalse(Files.exists(fixture.output));
        assertTrue(Files.readString(firstRun.executionCheckpointPath()).contains("\"status\": \"CANCELLED\""));
        var restarted = fixture.controller(Cut.NONE);
        var interrupted = restarted.restore().orElseThrow();
        assertEquals(State.INTERRUPTED, interrupted.updates().getFirst().state());
        assertTrue(interrupted.resumable());
        assertEquals(0, interrupted.outcome().overall().quality().proofComplete());

        Path occupied = plan.entries().get(1).destination().orElseThrow();
        Files.writeString(occupied, "unrelated destination", StandardOpenOption.CREATE_NEW);
        restarted.resume(interrupted.id(), update -> { });

        var completed = restarted.restore().orElseThrow();
        assertEquals(interrupted.id(), completed.id());
        assertEquals(interrupted.rowIds(), completed.rowIds());
        assertEquals(interrupted.executionOrder(), completed.executionOrder());
        assertEquals(plan, completed.plan());
        assertEquals(List.of(State.PUBLISHED, State.CONFLICT, State.PUBLISHED),
                completed.updates().stream().map(Update::state).toList());
        assertEquals(2, completed.outcome().overall().quality().proofComplete());
        assertEquals(97, completed.updates().getFirst().result().orElseThrow().targetVmaf());
        assertEquals(3, fixture.encoder.encodes);
        assertFalse(completed.resumable());
        assertEquals("unrelated destination", Files.readString(occupied));
        for (var entry : plan.entries()) {
            assertEquals("original bytes", Files.readString(entry.source()));
        }
    }

    @Test
    void reordersASavedBatchAndKeepsACompetingDestinationIntactOnResume() throws Exception {
        var fixture = new Fixture();
        var plan = fixture.threeVideos();
        var controller = fixture.controller(Cut.NONE);
        var control = new BatchRunControl(order -> { });
        control.finishAfterCurrent();
        controller.start(plan, 97, AudioMode.COPY, VideoTreatment.PRESERVE, update -> { }, control);
        var saved = controller.restore().orElseThrow();
        assertEquals(List.of(0, 2, 1), controller.movePending(saved.id(), saved.rowIds().get(2), Move.EARLIER));
        var third = plan.entries().get(2);
        Files.writeString(third.destination().orElseThrow(), "already there");

        var reopened = fixture.controller(Cut.NONE);
        assertEquals(List.of(0, 2, 1), reopened.restore().orElseThrow().executionOrder());
        var attempted = new ArrayList<Integer>();
        reopened.resume(saved.id(), update -> {
            if (update.step().orElse(null) == ConversionStage.VALIDATING) {
                attempted.add(update.index());
            }
        });
        var completed = reopened.restore().orElseThrow();
        assertEquals(List.of(0, 2, 1), attempted);
        assertEquals(State.CONFLICT, completed.updates().get(2).state());
        assertEquals("already there", Files.readString(third.destination().orElseThrow()));
        assertEquals("original bytes", Files.readString(third.source()));
        assertThrows(BatchStoreException.class,
                () -> reopened.movePending(saved.id(), saved.rowIds().get(2), Move.EARLIER));
    }

    @Test
    void resumesAfterACutBeforePublicationAndKeepsTheApprovedTarget() throws Exception {
        var fixture = new Fixture();
        var firstRun = fixture.controller(Cut.BEFORE_LINK);
        assertThrows(StopProcess.class, () -> firstRun.start(fixture.plan, 97, update -> { }));
        assertFalse(Files.exists(fixture.output));

        var restarted = fixture.controller(Cut.NONE);
        var recovered = restarted.restore().orElseThrow();
        assertTrue(recovered.resumable());
        assertEquals(97, recovered.targetVmaf());
        assertEquals(State.INTERRUPTED, recovered.updates().getFirst().state());
        assertEquals(fixture.plan, recovered.plan());
        restarted.resume(recovered.id(), update -> { });

        var report = restarted.restore().orElseThrow();
        assertFalse(report.resumable());
        var result = report.updates().getFirst().result().orElseThrow();
        assertEquals(97, result.targetVmaf());
        assertEquals(new BigDecimal("98.5"), result.vmafScore().orElseThrow());
        var chroma = result.chroma().orElseThrow();
        assertEquals(50, chroma.frameCount());
        assertTrue(chroma.meetsMinimum());
        assertEquals("verified", Files.readString(fixture.output));
        assertEquals("original bytes", Files.readString(fixture.source));
        assertTrue(result.candidateBytes() < result.sourceBytes());
        assertEquals(2, fixture.encoder.encodes);
    }

    @Test
    void resumesWithTheApprovedLutAndLeavesTheOriginalsIntact() throws Exception {
        var fixture = new Fixture();
        Path lut = Files.writeString(directory.resolve("rendu choisi.cube"), "approved LUT bytes");
        var treatment = SelectLut.fromFile(lut, fixture.files);
        assertThrows(StopProcess.class, () -> fixture.controller(Cut.BEFORE_LINK)
                .start(fixture.plan, 97, AudioMode.COPY, treatment, update -> { }));
        assertFalse(Files.exists(fixture.output));

        var restarted = fixture.controller(Cut.NONE);
        var recovered = restarted.restore().orElseThrow();
        assertEquals(treatment, recovered.videoTreatment());
        assertEquals(State.INTERRUPTED, recovered.updates().getFirst().state());
        restarted.resume(recovered.id(), update -> { });

        var completed = restarted.restore().orElseThrow();
        assertEquals(State.PUBLISHED, completed.updates().getFirst().state());
        assertEquals(treatment, completed.videoTreatment());
        assertEquals(List.of(treatment, treatment), fixture.encoder.treatments);
        assertEquals("original bytes", Files.readString(fixture.source));
        assertEquals("approved LUT bytes", Files.readString(lut));
        var unavailable = assertThrows(ConversionPreflightException.class,
                () -> restarted.comparePublished(completed.id(), 0, (source, output, report, position) -> {
                    throw new AssertionError("A source frame without the chosen LUT cannot be compared here");
                }, PassagePreview.Position.MIDDLE));
        assertEquals(ConversionPreflightException.Reason.PREVIEW_LUT_UNAVAILABLE, unavailable.reason());
    }

    @Test
    void recognizesTheVerifiedOutputAfterACutImmediatelyAfterPublication() throws Exception {
        var fixture = new Fixture();
        var firstRun = fixture.controller(Cut.AFTER_LINK);
        assertThrows(StopProcess.class, () -> firstRun.start(fixture.plan, 97, update -> { }));
        assertEquals("verified", Files.readString(fixture.output));

        var restarted = fixture.controller(Cut.NONE);
        var recovered = restarted.restore().orElseThrow();
        assertFalse(recovered.resumable());
        assertEquals(State.PUBLISHED, recovered.updates().getFirst().state());
        assertEquals("original bytes", Files.readString(fixture.source));
        restarted.resume(recovered.id(), update -> { });
        assertEquals(1, fixture.encoder.encodes);
        assertEquals("verified", Files.readString(fixture.output));
    }

    @Test
    void archivesTheVerifiedOutputAfterACutBeforeThePublishedVerdictWasSaved() throws Exception {
        var fixture = new Fixture();
        assertThrows(StopProcess.class, () -> fixture.controller(Cut.AFTER_LINK)
                .start(fixture.plan, 97, update -> { }));
        UUID id;
        Av1ConversionResult prepared;
        try (var locked = new LocalBatchStore(fixture.storeDirectory).open()) {
            var active = locked.load().orElseThrow();
            assertEquals(Phase.PREPARED, active.rows().getFirst().phase());
            prepared = active.rows().getFirst().result().orElseThrow();
            assertTrue(prepared.publicationReceipt().isPresent());
            id = active.id();
        }

        var restarted = fixture.controller(Cut.NONE);
        restarted.archive(id);

        assertTrue(restarted.restore().isEmpty());
        var archived = restarted.restoreArchived(id);
        assertFalse(archived.resumable());
        assertEquals(State.PUBLISHED, archived.updates().getFirst().state());
        assertEquals(prepared.publicationReceipt(), archived.updates().getFirst().result().orElseThrow().publicationReceipt());
        assertEquals(1, archived.outcome().overall().quality().proofComplete());
        assertEquals(Optional.of(PublishedOutputStatus.MATCHES), archived.updates().getFirst().outputStatus());
        assertEquals("verified", Files.readString(fixture.output));
        assertEquals("original bytes", Files.readString(fixture.source));
        assertEquals(1, fixture.encoder.encodes);
        var profile = archived.savings().profiles().getFirst();
        assertEquals(Optional.of("ffv1"), profile.codec());
        assertEquals(BatchSavings.Orientation.LANDSCAPE, profile.orientation());
        assertEquals(BigInteger.valueOf(Files.size(fixture.source) - Files.size(fixture.output)), profile.summary().savedBytes());
        Files.delete(fixture.source);
        assertEquals(archived.savings(), restarted.restoreArchived(id).savings());
    }

    @Test
    void preservesAnUnrelatedFileThatOccupiedTheDestinationAfterTheCut() throws Exception {
        var fixture = new Fixture();
        var firstRun = fixture.controller(Cut.BEFORE_LINK);
        assertThrows(StopProcess.class, () -> firstRun.start(fixture.plan, 97, update -> { }));
        Files.writeString(fixture.output, "external");

        var recovered = fixture.controller(Cut.NONE).restore().orElseThrow();

        assertFalse(recovered.resumable());
        assertEquals(State.CONFLICT, recovered.updates().getFirst().state());
        assertTrue(recovered.updates().getFirst().result().isEmpty());
        assertEquals("external", Files.readString(fixture.output));
        assertEquals("original bytes", Files.readString(fixture.source));
        assertEquals(1, fixture.encoder.encodes);
    }

    @Test
    void preservesAnExistingOutputWhenThePreparedProofDidNotSurvive() throws Exception {
        var fixture = new Fixture();
        assertThrows(StopProcess.class, () -> fixture.controller(Cut.AFTER_LINK)
                .start(fixture.plan, 97, update -> { }));
        var store = new LocalBatchStore(fixture.storeDirectory);
        try (var locked = store.open()) {
            var raw = locked.load().orElseThrow();
            var prepared = raw.rows().getFirst();
            assertEquals(Phase.PREPARED, prepared.phase());
            locked.saveRow(raw.id(), 0, new StoredRow(Phase.RUNNING, Optional.empty(), prepared.sourceSha256(),
                    Optional.empty(), Optional.empty()));
        }

        var restarted = fixture.controller(Cut.NONE);
        var recovered = restarted.restore().orElseThrow();
        assertTrue(recovered.resumable());
        restarted.resume(recovered.id(), update -> { });

        assertEquals(State.CONFLICT, restarted.restore().orElseThrow().updates().getFirst().state());
        assertEquals(1, fixture.encoder.encodes);
        assertEquals("verified", Files.readString(fixture.output));
        assertEquals("original bytes", Files.readString(fixture.source));
    }

    @Test
    void retainsThePreparedProofUntilAMissingDestinationIsWritableAgain() throws Exception {
        var fixture = new Fixture();
        Path exports = Files.createDirectory(directory.resolve("exports"));
        assumeTrue(Files.getFileStore(exports).supportsFileAttributeView("posix"));
        var plan = new PlanAv1Batch(fixture.files).plan(new BatchRequest(List.of(fixture.source), List.of(),
                Optional.of(exports), false, "-av1"));
        assertThrows(StopProcess.class, () -> fixture.controller(Cut.BEFORE_LINK)
                .start(plan, 95, update -> { }));
        var controller = fixture.controller(Cut.NONE);
        var permissions = Files.getPosixFilePermissions(exports);
        try {
            Files.setPosixFilePermissions(exports, PosixFilePermissions.fromString("r-x------"));
            assumeFalse(Files.isWritable(exports));
            var report = controller.restore().orElseThrow();
            assertTrue(report.resumable());
            assertEquals(0, report.outcome().overall().quality().proofComplete());
            assertTrue(report.updates().getFirst().result().isEmpty());
            controller.resume(report.id(), update -> { throw new AssertionError("The destination is read-only"); });
            try (var locked = new LocalBatchStore(fixture.storeDirectory).open()) {
                var prepared = locked.load().orElseThrow().rows().getFirst();
                assertEquals(Phase.PREPARED, prepared.phase());
                assertTrue(prepared.result().orElseThrow().publicationReceipt().isPresent());
            }
        } finally {
            Files.setPosixFilePermissions(exports, permissions);
        }

        assertEquals(1, fixture.encoder.encodes);
        var ready = controller.restore().orElseThrow();
        controller.resume(ready.id(), update -> { });
        assertEquals(State.PUBLISHED, controller.restore().orElseThrow().updates().getFirst().state());
        assertEquals("original bytes", Files.readString(fixture.source));
    }

    @Test
    void observesAMovedOrReplacedOutputWithoutChangingThePublishedVerdict() throws Exception {
        var fixture = new Fixture();
        var controller = fixture.controller(Cut.NONE);
        controller.start(fixture.plan, 97, update -> { });
        var recorded = controller.restore().orElseThrow();
        var historical = recorded.updates().getFirst().result().orElseThrow();
        assertEquals(Optional.of(PublishedOutputStatus.MATCHES), recorded.updates().getFirst().outputStatus());
        var store = new LocalBatchStore(fixture.storeDirectory);
        StoredRow savedRow;
        try (var locked = store.open()) {
            savedRow = locked.load().orElseThrow().rows().getFirst();
        }

        Path moved = Files.move(fixture.output, directory.resolve("export moved.mkv"));
        var missing = controller.restore().orElseThrow();
        assertFalse(missing.resumable());
        assertEquals(State.PUBLISHED, missing.updates().getFirst().state());
        assertEquals(historical, missing.updates().getFirst().result().orElseThrow());
        assertEquals(Optional.of(PublishedOutputStatus.MISSING), missing.updates().getFirst().outputStatus());

        Files.writeString(fixture.output, "external");
        var changed = controller.restore().orElseThrow();
        assertFalse(changed.resumable());
        assertEquals(State.PUBLISHED, changed.updates().getFirst().state());
        assertEquals(Optional.of(PublishedOutputStatus.REPLACED), changed.updates().getFirst().outputStatus());
        assertEquals(historical, changed.updates().getFirst().result().orElseThrow());
        controller.resume(changed.id(), update -> { throw new AssertionError("A published row must not be retried"); });
        assertEquals(1, fixture.encoder.encodes);
        assertEquals("external", Files.readString(fixture.output));
        assertEquals("original bytes", Files.readString(fixture.source));
        assertEquals("verified", Files.readString(moved));
        try (var locked = store.open()) {
            assertEquals(savedRow, locked.load().orElseThrow().rows().getFirst());
        }

        Files.copy(moved, fixture.output, StandardCopyOption.REPLACE_EXISTING);
        assertEquals(Optional.of(PublishedOutputStatus.MATCHES),
                controller.restore().orElseThrow().updates().getFirst().outputStatus());
    }

    @Test
    void keepsAnUnavailableOutputVolumeDistinctFromAMissingVideo() throws Exception {
        var fixture = new Fixture();
        var exportRoot = Files.createDirectory(directory.resolve("exports"));
        var plan = new PlanAv1Batch(fixture.files).plan(new BatchRequest(List.of(fixture.source), List.of(),
                Optional.of(exportRoot), false, "-av1"));
        var controller = fixture.controller(Cut.NONE);
        controller.start(plan, 95, update -> { });
        Path offline = Files.move(exportRoot, directory.resolve("offline"));

        var saved = controller.restore().orElseThrow();
        assertEquals(State.PUBLISHED, saved.updates().getFirst().state());
        assertEquals(Optional.of(PublishedOutputStatus.UNAVAILABLE), saved.updates().getFirst().outputStatus());
        assertEquals(1, saved.outcome().overall().quality().proofComplete());
        assertEquals(0, saved.outcome().overall().savings().available());
        assertFalse(saved.resumable());
        assertEquals("original bytes", Files.readString(fixture.source));

        Files.move(offline, exportRoot);
        assertEquals(Optional.of(PublishedOutputStatus.MATCHES),
                controller.restore().orElseThrow().updates().getFirst().outputStatus());
    }

    @Test
    void comparesOnlyTheExactPublishedFilesRecordedInTheReport() throws Exception {
        var fixture = new Fixture();
        var controller = fixture.controller(Cut.NONE);
        controller.start(fixture.plan, 97, update -> { });
        var saved = controller.restore().orElseThrow();
        var selected = new PassagePreview.Comparison(Duration.ofMillis(500), new byte[] {1}, new byte[] {2});
        PassagePreview preview = (source, output, report, position) -> {
            assertEquals(fixture.source.toRealPath(), source);
            assertEquals(fixture.output, output);
            assertEquals(Duration.ofSeconds(1), report.duration());
            assertEquals(PassagePreview.Position.MIDDLE, position);
            return selected;
        };
        assertEquals(selected, controller.comparePublished(saved.id(), 0, preview, PassagePreview.Position.MIDDLE));

        Files.writeString(fixture.output, "external");
        var failure = assertThrows(ConversionPreflightException.class,
                () -> controller.comparePublished(saved.id(), 0, (source, output, report, position) -> {
                    throw new AssertionError("The preview must not use a substituted output");
                }, PassagePreview.Position.MIDDLE));

        assertEquals(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED, failure.reason());
        assertEquals("external", Files.readString(fixture.output));
        assertEquals("original bytes", Files.readString(fixture.source));
    }

    @Test
    void discardsTheComparisonIfAFileChangesDuringExtraction() throws Exception {
        var fixture = new Fixture();
        var controller = fixture.controller(Cut.NONE);
        controller.start(fixture.plan, 97, update -> { });
        var saved = controller.restore().orElseThrow();

        var changed = assertThrows(ConversionPreflightException.class,
                () -> controller.comparePublished(saved.id(), 0, (source, output, report, position) -> {
                    Files.writeString(output, "external replacement");
                    return new PassagePreview.Comparison(Duration.ZERO, new byte[] {1}, new byte[] {2});
                }, PassagePreview.Position.MIDDLE));

        assertEquals(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED, changed.reason());
        assertEquals("external replacement", Files.readString(fixture.output));
    }

    @Test
    void revalidatesSourceBytesEvenWhenSizeAndModificationTimeMatchThePreview() throws Exception {
        var fixture = new Fixture();
        var firstRun = fixture.controller(Cut.BEFORE_LINK);
        var modificationTime = Files.getLastModifiedTime(fixture.source);
        assertThrows(StopProcess.class, () -> firstRun.start(fixture.plan, 97, update -> { }));
        Files.writeString(fixture.source, "different data");
        Files.setLastModifiedTime(fixture.source, modificationTime);

        var restarted = fixture.controller(Cut.NONE);
        var recovered = restarted.restore().orElseThrow();
        var store = new LocalBatchStore(fixture.storeDirectory);
        try (var locked = store.open()) {
            var row = locked.load().orElseThrow().rows().getFirst();
            assertEquals(Phase.INTERRUPTED, row.phase());
            assertEquals("ffv1", row.mediaDiagnostic().orElseThrow().video().get(Field.CODEC));
        }
        restarted.resume(recovered.id(), update -> { });

        var failed = restarted.restore().orElseThrow().updates().getFirst();
        assertEquals(State.FAILED, failed.state());
        var error = assertInstanceOf(ConversionPreflightException.class, failed.error().orElseThrow());
        assertEquals(ConversionPreflightException.Reason.SOURCE_CHANGED, error.reason());
        try (var locked = store.open()) {
            assertTrue(locked.load().orElseThrow().rows().getFirst().mediaDiagnostic().isEmpty());
        }
        assertEquals(1, fixture.encoder.encodes);
        assertFalse(Files.exists(fixture.output));
        assertEquals("different data", Files.readString(fixture.source));
    }

    @Test
    void doesNotAllowAReplacementOfAnUnfinishedPlanOrArchiveOfADifferentPlan() throws Exception {
        var fixture = new Fixture();
        var firstRun = fixture.controller(Cut.BEFORE_LINK);
        assertThrows(StopProcess.class, () -> firstRun.start(fixture.plan, 97, update -> { }));
        var restarted = fixture.controller(Cut.NONE);
        var recovered = restarted.restore().orElseThrow();

        var unfinished = assertThrows(BatchStoreException.class, () -> restarted.start(fixture.plan, 95, update -> { }));
        assertEquals(BatchStoreException.Reason.UNFINISHED, unfinished.reason());
        assertThrows(BatchStoreException.class, () -> restarted.archive(UUID.randomUUID()));
        assertEquals(recovered.id(), restarted.restore().orElseThrow().id());
        restarted.archive(recovered.id());
        assertTrue(restarted.restore().isEmpty());
        assertEquals(recovered.id(), restarted.restoreArchived(recovered.id()).id());
        assertEquals("original bytes", Files.readString(fixture.source));
    }

    @Test
    void resumesOnlyTheRemainingEntriesAfterOneFileHasBeenPublished() throws Exception {
        var fixture = new Fixture();
        var other = Files.writeString(directory.resolve("autre.mkv"), "another source");
        var plan = new PlanAv1Batch(fixture.files).plan(new BatchRequest(List.of(fixture.source, other),
                List.of(), Optional.empty(), false, "-av1"));
        var runner = fixture.controller(Cut.NONE);
        var interrupted = new ArrayList<State>();
        try {
            runner.start(plan, 95, update -> {
                interrupted.add(update.state());
                if (update.state() == State.PUBLISHED) {
                    Thread.currentThread().interrupt();
                }
            });
        } finally {
            Thread.interrupted();
        }
        assertEquals(List.of(State.PUBLISHED, State.NOT_RUN),
                interrupted.stream().filter(state -> state != State.RUNNING).toList());

        var restarted = fixture.controller(Cut.NONE);
        var recovered = restarted.restore().orElseThrow();
        var finished = new ArrayList<Integer>();
        restarted.resume(recovered.id(), update -> {
            if (update.state() == State.PUBLISHED) {
                finished.add(update.index());
            }
        });
        assertEquals(List.of(1), finished);
        assertEquals(2, fixture.encoder.encodes);
        assertEquals("original bytes", Files.readString(fixture.source));
        assertEquals("another source", Files.readString(other));
    }

    @Test
    void restoresTheBatchBlockedByMissingToolsAndWaitsForAnExplicitResume() throws Exception {
        var fixture = new Fixture();
        var old = fixture.controller(Cut.NONE,
                () -> new EncodingToolStatus(Optional.empty(), Optional.empty(), false, false));
        old.start(fixture.plan, 97, update -> { });
        var blocked = old.restore().orElseThrow();
        assertFalse(blocked.resumable());
        assertEquals(State.FAILED, blocked.updates().getFirst().state());
        var previousFailure = assertInstanceOf(ConversionPreflightException.class,
                blocked.updates().getFirst().error().orElseThrow());
        assertEquals(ConversionPreflightException.Reason.FFMPEG_MISSING, previousFailure.reason());

        var repaired = fixture.controller(Cut.NONE);
        var ready = repaired.restore().orElseThrow();
        assertTrue(ready.resumable());
        assertEquals(blocked.id(), ready.id());
        assertEquals(blocked.plan(), ready.plan());
        assertEquals(97, ready.targetVmaf());
        assertEquals(State.NOT_RUN, ready.updates().getFirst().state());
        assertTrue(ready.updates().getFirst().error().isEmpty());
        assertFalse(Files.exists(fixture.output));
        assertEquals(0, fixture.encoder.encodes);

        repaired.resume(ready.id(), update -> { });

        var result = repaired.restore().orElseThrow().updates().getFirst().result().orElseThrow();
        assertTrue(result.published());
        assertTrue(result.candidateBytes() < result.sourceBytes());
        assertTrue(result.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(97)) >= 0);
        assertEquals("verified", Files.readString(fixture.output));
        assertEquals("original bytes", Files.readString(fixture.source));
        assertEquals(1, fixture.encoder.encodes);
    }

    @Test
    void restoresAToolCheckTimeoutAndMakesTheRowsReadyOnceToolsRespond() throws Exception {
        var fixture = new Fixture();
        var unavailable = fixture.controller(Cut.NONE, () -> {
            throw ConversionFailure.operation(ConversionFailure.Reason.TIMEOUT, new IOException("probe deadline"));
        });
        unavailable.start(fixture.plan, 95, update -> { });
        var blocked = unavailable.restore().orElseThrow();
        assertFalse(blocked.resumable());
        var timeout = assertInstanceOf(ConversionFailure.class, blocked.updates().getFirst().error().orElseThrow());
        assertEquals(ConversionStage.VALIDATING, timeout.step());
        assertEquals(ConversionFailure.Reason.TOOL_CHECK_TIMEOUT, timeout.reason());

        var working = fixture.controller(Cut.NONE);
        var ready = working.restore().orElseThrow();
        assertTrue(ready.resumable());
        assertEquals(State.NOT_RUN, ready.updates().getFirst().state());
        assertEquals(0, fixture.encoder.encodes);
        working.resume(ready.id(), update -> { });
        assertEquals(State.PUBLISHED, working.restore().orElseThrow().updates().getFirst().state());
        assertEquals("original bytes", Files.readString(fixture.source));
    }

    @ParameterizedTest
    @CsvSource({"TIMECODE_TRACK,,", "UNSUPPORTED_PIXEL_FORMAT,,", "UNSUPPORTED_PIXEL_FORMAT,yuvj420p,",
            "ADDITIONAL_TRACK,,", "ADDITIONAL_TRACK,,'raw '", "UNSUPPORTED_VIDEO_METADATA,,",
            "MP4_DISPLAY_PROFILE,,", "MP4_DISPLAY_MATRIX,,", "UNSUPPORTED_VIDEO_FRAME_METADATA,,",
            "MP4_COLOR_DECLARATION,,", "MP4_TRANSFER_CONFLICT,,", "METT_SAMPLE_TIMELINE,,"})
    void restoresTheSpecificSourceRefusalAfterReopeningTheLot(UnsupportedSourceException.Reason reason,
                                                             String pixelFormat, String trackTag) throws Exception {
        var fixture = new Fixture();
        var track = Optional.ofNullable(trackTag).map(tag -> new DetectedTrack("data", "bin_data", tag));
        var refusal = UnsupportedSourceException.restored(reason, Optional.ofNullable(pixelFormat), track);
        var verifier = new Av1Verifier() {
            @Override
            public Duration validateSource(Path source, Path directory) throws IOException {
                throw refusal;
            }

            @Override
            public PublicationEvidence verify(Path source, Path candidate, Path directory) {
                throw new AssertionError("A source refused during validation must never reach verification");
            }
        };
        fixture.controller(Cut.NONE, Fixture::completeTools, verifier).start(fixture.plan, 95, update -> { });

        var reopened = fixture.controller(Cut.NONE);
        var snapshot = reopened.restore().orElseThrow();
        var restored = snapshot.updates().getFirst();

        assertEquals(State.REJECTED, restored.state());
        var error = assertInstanceOf(UnsupportedSourceException.class, restored.error().orElseThrow());
        assertEquals(reason, error.reason());
        assertEquals(Optional.ofNullable(pixelFormat), error.detectedPixelFormat());
        assertEquals(track, error.detectedTrack());
        assertEquals(0, fixture.encoder.encodes);
        assertFalse(Files.exists(fixture.output));
        assertEquals("original bytes", Files.readString(fixture.source));
        reopened.archive(snapshot.id());
        Files.delete(fixture.source);
        try (var locked = new LocalBatchStore(fixture.storeDirectory).open()) {
            var row = locked.loadArchived(snapshot.id()).orElseThrow().rows().getFirst();
            var diagnostic = row.mediaDiagnostic().orElseThrow();
            assertEquals("ffv1", diagnostic.video().get(Field.CODEC));
            assertEquals("320", diagnostic.video().get(Field.WIDTH));
            assertEquals("180", diagnostic.video().get(Field.HEIGHT));
        }
    }

    @ParameterizedTest
    @EnumSource(value = ConversionFailure.Reason.class, mode = EnumSource.Mode.EXCLUDE,
            names = {"PROCESSING", "TOOL_CHECK_TIMEOUT"})
    void restoresThePhaseAndSpecificOperationalError(ConversionFailure.Reason reason) throws Exception {
        var fixture = new Fixture();
        var verifier = new Av1Verifier() {
            @Override
            public Duration validateSource(Path source, Path directory) {
                return Duration.ofSeconds(2);
            }

            @Override
            public PublicationEvidence verify(Path source, Path candidate, Path directory) throws IOException {
                throw ConversionFailure.operation(reason, new IOException("native details"));
            }
        };
        var current = new ArrayList<Update>();
        fixture.controller(Cut.NONE, Fixture::completeTools, verifier).start(fixture.plan, 95, current::add);

        var observed = assertInstanceOf(ConversionFailure.class, current.getLast().error().orElseThrow());
        var restored = fixture.controller(Cut.NONE).restore().orElseThrow().updates().getFirst();
        var error = assertInstanceOf(ConversionFailure.class, restored.error().orElseThrow());
        assertEquals(State.FAILED, restored.state());
        assertEquals(ConversionStage.VERIFYING, error.step());
        assertEquals(reason, error.reason());
        assertEquals(observed.issueCode(), error.issueCode());
        assertNull(error.getCause());
        assertFalse(Files.exists(fixture.output));
        assertEquals("original bytes", Files.readString(fixture.source));
    }

    @Test
    void rechecksToolsOnceAndLeavesUnrelatedOutcomesIntact() throws Exception {
        var fixture = new Fixture();
        var inputs = new ArrayList<Path>();
        for (int index = 0; index < 9; index++) {
            inputs.add(Files.writeString(directory.resolve("film-" + index + ".mkv"), "an original file"));
        }
        var plan = new PlanAv1Batch(fixture.files).plan(new BatchRequest(inputs, List.of(), Optional.empty(),
                false, "-av1"));
        var saved = StoredBatch.start(plan, 95, AudioMode.COPY, VideoTreatment.PRESERVE);
        Path verified = Files.writeString(plan.entries().get(5).destination().orElseThrow(), "verified");
        var result = new Av1ConversionResult(verified, 95, 32, Optional.of(new BigDecimal("97.5")), 16, 8,
                Optional.empty(), false);
        var published = new StoredRow(Phase.PUBLISHED, Optional.of(result), Optional.empty(),
                Optional.of(fixture.files.sha256(verified)), Optional.empty());
        var refused = new StoredRow(Phase.REJECTED, Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of("UNSUPPORTED_SOURCE"));
        var conflict = new StoredRow(Phase.CONFLICT, Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of(StoredRow.EXISTS));
        var changed = new StoredRow(Phase.FAILED, Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of("SOURCE_CHANGED"));
        var unchanged = List.of(published, refused, conflict, changed);
        var rows = new ArrayList<StoredRow>();
        for (String code : List.of("FFMPEG_MISSING", "FFPROBE_MISSING", "SVT_AV1_MISSING", "VMAF_MISSING", "TOOL_CHECK_FAILED")) {
            rows.add(new StoredRow(Phase.FAILED, Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(code)));
        }
        rows.addAll(unchanged);
        var store = new LocalBatchStore(fixture.storeDirectory);
        try (var locked = store.open()) {
            locked.replace(new StoredBatch(saved.id(), 95, plan, rows));
        }
        var checkCount = new AtomicInteger();
        var repaired = fixture.controller(Cut.NONE, () -> {
            checkCount.incrementAndGet();
            return Fixture.completeTools();
        });

        var unlocked = repaired.restore().orElseThrow();

        assertEquals(1, checkCount.get());
        assertEquals(List.of(State.NOT_RUN, State.NOT_RUN, State.NOT_RUN, State.NOT_RUN, State.NOT_RUN,
                State.PUBLISHED, State.REJECTED, State.CONFLICT, State.FAILED),
                unlocked.updates().stream().map(Update::state).toList());
        var legacyRefusal = assertInstanceOf(UnsupportedSourceException.class,
                unlocked.updates().get(6).error().orElseThrow());
        assertEquals(UnsupportedSourceException.Reason.UNKNOWN, legacyRefusal.reason());
        assertTrue(legacyRefusal.detectedPixelFormat().isEmpty());
        try (var locked = store.open()) {
            assertEquals(unchanged, locked.load().orElseThrow().rows().subList(5, 9));
        }
        assertEquals("verified", Files.readString(verified));
        assertEquals(0, fixture.encoder.encodes);
    }

    private enum Cut { NONE, BEFORE_LINK, AFTER_LINK, REPLACE_BEFORE_LINK, INTERRUPT_FLUSH }

    private static final class StopProcess extends Error {
        @java.io.Serial
        private static final long serialVersionUID = 1L;
    }

    private final class Fixture {
        private final Path source = Files.writeString(directory.resolve("été.mkv"), "original bytes");
        private final Path output;
        private final BatchPlan plan;
        private final LocalBatchFiles files = new LocalBatchFiles();
        private final Path storeDirectory = directory.resolve("state");
        private final Encoder encoder = new Encoder();

        Fixture() throws Exception {
            plan = new PlanAv1Batch(files).plan(new BatchRequest(List.of(source), List.of(), Optional.empty(), false, "-av1"));
            output = plan.entries().getFirst().destination().orElseThrow();
        }

        BatchPlan threeVideos() throws IOException, InterruptedException {
            var second = Files.writeString(directory.resolve("second.mkv"), "original bytes");
            var third = Files.writeString(directory.resolve("third.mkv"), "original bytes");
            return new PlanAv1Batch(files).plan(new BatchRequest(List.of(source, second, third), List.of(),
                    Optional.empty(), false, "-av1"));
        }

        DurableAv1Batch controller(Cut cut) {
            return controller(cut, Fixture::completeTools);
        }

        DurableAv1Batch controller(Cut cut, EncodingToolsProbe tools) {
            return controller(cut, tools, new Verifier());
        }

        DurableAv1Batch controller(Cut cut, EncodingToolsProbe tools, Av1Verifier verifier) {
            var workspace = new LocalConversionWorkspace();
            var converter = new ConvertAv1(encoder, verifier, (input, destination) ->
                    new StagingWithCut(workspace.open(input, destination), cut), tools);
            return new DurableAv1Batch(new ConvertAv1Batch(converter, files), files,
                    path -> new VideoInfo("ffv1", 320, 180, "yuv420p", Optional.of(Duration.ofSeconds(2)), Files.size(path)),
                    new LocalBatchStore(storeDirectory));
        }

        void assertCandidateRefused(Update terminal) throws IOException {
            assertEquals(State.FAILED, terminal.state());
            assertTrue(terminal.result().isEmpty());
            assertFalse(Files.exists(output));
            assertEquals("original bytes", Files.readString(source));
            assertEquals(1, encoder.encodes);
            try (var locked = new LocalBatchStore(storeDirectory).open()) {
                var row = locked.load().orElseThrow().rows().getFirst();
                assertEquals(Phase.FAILED, row.phase());
                assertTrue(row.outputSha256().isEmpty());
                assertTrue(row.result().isEmpty());
            }
        }

        void assertPreparedProof(Path candidate) throws IOException, InterruptedException {
            var prepared = new Properties();
            // The running controller still holds the store's exclusive session.
            try (var rows = Files.newDirectoryStream(storeDirectory, "row-*.properties");
                 var row = Files.newBufferedReader(rows.iterator().next())) {
                prepared.load(row);
            }
            assertEquals(Phase.PREPARED.name(), prepared.getProperty("row.phase"));
            assertEquals(files.sha256(candidate), prepared.getProperty("row.outputSha256"));
        }

        private static EncodingToolStatus completeTools() {
            return new EncodingToolStatus(Optional.of("8.1.4"), Optional.of("8.1.4"), true, true);
        }
    }

    private static final class Encoder implements Av1Encoder {
        private int encodes;
        private Path candidate;
        private final List<VideoTreatment> treatments = new ArrayList<>();
        private final List<AudioMode> audioModes = new ArrayList<>();

        @Override
        public BigDecimal sampleScore(Path source, Duration duration, Path directory, int crf) {
            return new BigDecimal("98.5");
        }

        @Override
        public PreparedSamples prepareSamples(Path source, Duration duration, Path workDirectory,
                                              VideoTreatment treatment) throws IOException, InterruptedException {
            return prepareSamples(source, duration, workDirectory);
        }

        @Override
        public void encode(Path source, Path candidate, int crf, AudioMode audioMode, VideoTreatment treatment,
                           LongConsumer encodedFrames) throws IOException {
            treatments.add(treatment);
            audioModes.add(audioMode);
            encode(source, candidate, crf);
        }

        @Override
        public void encode(Path source, Path candidate, int crf) throws IOException {
            encodes++;
            this.candidate = candidate;
            Files.writeString(candidate, "verified");
        }
    }

    private static DurableAv1Batch learningController(LearningEncoder encoder, LocalBatchFiles files, Path state) {
        var converter = new ConvertAv1(encoder, new LearningVerifier(), new LocalConversionWorkspace(),
                Fixture::completeTools);
        return new DurableAv1Batch(new ConvertAv1Batch(converter, files), files, source -> {
            var details = new VideoInfo.Details("Main", Optional.of(new BigDecimal("59.7")), "progressive",
                    "bt709", "iec61966-2-1", "bt709", "tv", "1:1",
                    new VideoInfo.DisplayData(List.of(), OptionalInt.of(-90), List.of()), List.of(), 0);
            return new VideoInfo("hevc", 3840, 2160, "yuv420p", Optional.of(Duration.ofSeconds(2)),
                    Files.size(source), Optional.of(details));
        }, new LocalBatchStore(state));
    }

    private static final class LearningEncoder implements Av1Encoder {
        private final List<String> sampled = new ArrayList<>();
        private final List<Integer> encoded = new ArrayList<>();

        @Override
        public boolean supportsAdaptiveCrf() {
            return true;
        }

        @Override
        public Recipe recipe(Path source, Path workDirectory) {
            return new Recipe(OptionalInt.of(6), Optional.of("svt-av1-420-lp2-encoded-presentation-v2-pixel"), List.of(15));
        }

        @Override
        public BigDecimal sampleScore(Path source, Duration duration, Path directory, int crf) {
            sampled.add(source.getFileName().toString());
            return BigDecimal.valueOf(99);
        }

        @Override
        public void encode(Path source, Path candidate, int crf) throws IOException {
            encoded.add(crf);
            int bytes = switch (crf) {
                case 15 -> 101;
                case 10 -> 146;
                case 12 -> 125;
                case 11 -> 136;
                default -> throw new AssertionError("Unexpected CRF " + crf);
            };
            byte[] data = new byte[bytes];
            data[0] = (byte) crf;
            Files.write(candidate, data);
        }
    }

    private static final class LearningVerifier extends Verifier {
        @Override
        public PublicationEvidence verify(Path source, Path candidate, Path directory) throws IOException {
            int crf = Files.readAllBytes(candidate)[0];
            String score = switch (crf) {
                case 15 -> "94.287831";
                case 10 -> "97";
                case 12 -> source.getFileName().toString().equals("harder.mp4") ? "94.8" : "95.1";
                case 11 -> "95.1";
                default -> throw new AssertionError("Unexpected CRF " + crf);
            };
            var observations = super.verify(source, candidate, directory);
            var measurement = new VmafMeasurement("vmaf", "vmaf_v0.6.1", new BigDecimal(score),
                    Coverage.FULL_FILE, observations.expectedFrameCount());
            return new PublicationEvidence(observations.sourceBytes(), observations.candidateBytes(),
                    Optional.of(measurement), observations.mediaChecks(), Optional.empty(),
                    observations.expectedFrameCount(), observations.chroma());
        }
    }

    private static class Verifier implements Av1Verifier {
        @Override
        public PreparedSource prepareSource(Path source, Path directory, AudioMode audioMode,
                                            boolean reuseInspections, VideoTreatment treatment)
                throws IOException, InterruptedException {
            return prepareSource(source, directory, audioMode, reuseInspections);
        }

        @Override
        public Duration validateSource(Path source, Path directory) {
            return Duration.ofSeconds(2);
        }

        @Override
        public PublicationEvidence verify(Path source, Path candidate, Path directory) throws IOException {
            var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
            for (var check : MediaCheck.values()) {
                checks.put(check, CheckResult.PASSED);
            }
            var passage = new PassageQuality(new BigDecimal("96.2"), new BigDecimal("97.95"), Duration.ZERO,
                    Duration.ofSeconds(1), 0, 25);
            var measure = new VmafMeasurement("vmaf", "0.6.1", new BigDecimal("98.5"), Coverage.FULL_FILE,
                    OptionalLong.of(50), Optional.of(passage));
            var chroma = new ChromaMeasurement(50, BigDecimal.valueOf(42), BigDecimal.valueOf(42));
            return new PublicationEvidence(Files.size(source), Files.size(candidate), Optional.of(measure), checks,
                    Optional.empty(), OptionalLong.of(50), Optional.of(chroma));
        }
    }

    private record StagingWithCut(Staging delegate, Cut cut) implements Staging {
        @Override
        public Path directory() {
            return delegate.directory();
        }

        @Override
        public Optional<cernunos.slimdeo.domain.batch.FileIdentity> observedSourceIdentity() {
            return delegate.observedSourceIdentity();
        }

        @Override
        public Optional<String> sourceSha256() {
            return delegate.sourceSha256();
        }

        @Override
        public void checkSourceIdentity() throws IOException, InterruptedException {
            delegate.checkSourceIdentity();
        }

        @Override
        public void checkSource() throws IOException, InterruptedException {
            delegate.checkSource();
        }

        @Override
        public void checkSource(Consumer<ReadProgress> read) throws IOException, InterruptedException {
            delegate.checkSource(read);
        }

        @Override
        public CandidateFingerprint fingerprintCandidate(Path candidate, Consumer<ReadProgress> progress)
                throws IOException, InterruptedException {
            return delegate.fingerprintCandidate(candidate, progress);
        }

        @Override
        public void publish(CandidateFingerprint expected) throws IOException, InterruptedException {
            if (cut == Cut.INTERRUPT_FLUSH) {
                // Simulate cancellation while the candidate's file channel is being forced, before the link.
                Thread.currentThread().interrupt();
                throw new ClosedByInterruptException();
            }
            if (cut == Cut.BEFORE_LINK) {
                throw new StopProcess();
            }
            if (cut == Cut.REPLACE_BEFORE_LINK) {
                Path candidate = expected.identity().canonicalPath();
                Files.move(candidate, candidate.resolveSibling("verified-candidate.mkv"));
                Files.writeString(candidate, "tampered");
            }
            delegate.publish(expected);
            if (cut == Cut.AFTER_LINK) {
                throw new StopProcess();
            }
        }

        @Override
        public void discard(Path candidate) throws IOException {
            delegate.discard(candidate);
        }

        @Override
        public void close() throws IOException {
            if (cut != Cut.BEFORE_LINK && cut != Cut.AFTER_LINK) {
                delegate.close();
            }
            // A stopped process cannot clean its staging directory.
        }
    }
}
