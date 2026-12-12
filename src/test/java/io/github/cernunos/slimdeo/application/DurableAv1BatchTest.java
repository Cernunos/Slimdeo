// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongConsumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import io.github.cernunos.slimdeo.application.ConversionWorkspace.Staging;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.State;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.Update;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;
import io.github.cernunos.slimdeo.domain.PassageQuality;
import io.github.cernunos.slimdeo.domain.ChromaMeasurement;
import io.github.cernunos.slimdeo.domain.PublicationEvidence;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.CheckResult;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.MediaCheck;
import io.github.cernunos.slimdeo.domain.VmafMeasurement;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchStore;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DurableAv1BatchTest {
    @TempDir
    Path directory;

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
        var treatment = VideoTreatment.applyLut(lut, fixture.files);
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
        restarted.resume(recovered.id(), update -> { });

        var failed = restarted.restore().orElseThrow().updates().getFirst();
        assertEquals(State.FAILED, failed.state());
        var error = assertInstanceOf(ConversionPreflightException.class, failed.error().orElseThrow());
        assertEquals(ConversionPreflightException.Reason.SOURCE_CHANGED, error.reason());
        assertEquals(1, fixture.encoder.encodes);
        assertFalse(Files.exists(fixture.output));
        assertEquals("different data", Files.readString(fixture.source));
    }

    @Test
    void doesNotAllowAReplacementOfAnUnfinishedPlanOrDiscardOfADifferentPlan() throws Exception {
        var fixture = new Fixture();
        var firstRun = fixture.controller(Cut.BEFORE_LINK);
        assertThrows(StopProcess.class, () -> firstRun.start(fixture.plan, 97, update -> { }));
        var restarted = fixture.controller(Cut.NONE);
        var recovered = restarted.restore().orElseThrow();

        var unfinished = assertThrows(BatchStoreException.class, () -> restarted.start(fixture.plan, 95, update -> { }));
        assertEquals(BatchStoreException.Reason.UNFINISHED, unfinished.reason());
        assertThrows(BatchStoreException.class, () -> restarted.discard(java.util.UUID.randomUUID()));
        assertEquals(recovered.id(), restarted.restore().orElseThrow().id());
        restarted.discard(recovered.id());
        assertTrue(restarted.restore().isEmpty());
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

    @ParameterizedTest
    @CsvSource({"TIMECODE_TRACK,", "UNSUPPORTED_PIXEL_FORMAT,", "UNSUPPORTED_PIXEL_FORMAT,yuvj420p"})
    void restoresTheSpecificSourceRefusalAfterReopeningTheLot(UnsupportedSourceException.Reason reason,
                                                             String pixelFormat) throws Exception {
        var fixture = new Fixture();
        var verifier = new Av1Verifier() {
            @Override
            public Duration validateSource(Path source, Path directory) throws IOException {
                throw pixelFormat == null ? new UnsupportedSourceException(reason, null)
                        : UnsupportedSourceException.forPixelFormat(pixelFormat);
            }

            @Override
            public PublicationEvidence verify(Path source, Path candidate, Path directory) {
                throw new AssertionError("A source refused during validation must never reach verification");
            }
        };
        fixture.controller(Cut.NONE, Fixture::completeTools, verifier).start(fixture.plan, 95, update -> { });

        var restored = fixture.controller(Cut.NONE).restore().orElseThrow().updates().getFirst();

        assertEquals(State.REJECTED, restored.state());
        var error = assertInstanceOf(UnsupportedSourceException.class, restored.error().orElseThrow());
        assertEquals(reason, error.reason());
        assertEquals(Optional.ofNullable(pixelFormat), error.detectedPixelFormat());
        assertEquals(0, fixture.encoder.encodes);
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

    private enum Cut { NONE, BEFORE_LINK, AFTER_LINK }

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

        private static EncodingToolStatus completeTools() {
            return new EncodingToolStatus(Optional.of("8.1.4"), Optional.of("8.1.4"), true, true);
        }
    }

    private static final class Encoder implements Av1Encoder {
        private int encodes;
        private final List<VideoTreatment> treatments = new ArrayList<>();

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
            encode(source, candidate, crf);
        }

        @Override
        public void encode(Path source, Path candidate, int crf) throws IOException {
            encodes++;
            Files.writeString(candidate, "verified");
        }
    }

    private static final class Verifier implements Av1Verifier {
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
        public Optional<String> sourceSha256() {
            return delegate.sourceSha256();
        }

        @Override
        public void checkSource() throws IOException, InterruptedException {
            delegate.checkSource();
        }

        @Override
        public void publish(Path candidate) throws IOException {
            if (cut == Cut.BEFORE_LINK) {
                throw new StopProcess();
            }
            delegate.publish(candidate);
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
            if (cut == Cut.NONE) {
                delegate.close();
            }
            // A stopped process cannot clean its staging directory.
        }
    }
}
