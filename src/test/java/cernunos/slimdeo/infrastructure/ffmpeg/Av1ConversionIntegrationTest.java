// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.ConvertAv1Batch;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.DurableAv1Batch;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.Av1Encoder;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.EncoderInvocation.Encoder;
import cernunos.slimdeo.application.conversion.MkvSizeEstimate;
import cernunos.slimdeo.application.conversion.StageCost;
import cernunos.slimdeo.application.files.BatchFiles.ScanIssue;
import cernunos.slimdeo.application.files.BatchFiles.ScanProgress;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;
import cernunos.slimdeo.infrastructure.ffprobe.FfprobeDiscovery;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.files.LocalBatchStore;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import cernunos.slimdeo.infrastructure.files.LocalFolderCollections;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class Av1ConversionIntegrationTest {
    private static final String TEST_PATTERN = "testsrc2=size=320x180:rate=25";
    private static final int FULL_VIDEO_SECONDS = 4;
    @TempDir
    Path directory;

    @Test
    void reportsProgressOnTheJobThreadAndCanInterruptTheLiveProcess() throws Exception {
        var caller = Thread.currentThread();
        try {
            assertThrows(InterruptedException.class, () -> MediaCommands.runReportingFrames(directory, List.of(
                    "ffmpeg", "-v", "error", "-nostdin", "-re", "-f", "lavfi", "-i", TEST_PATTERN,
                    "-frames:v", "100", "-f", "null", "-"), Duration.ofSeconds(30), frames -> {
                assertSame(caller, Thread.currentThread());
                if (frames > 0 && frames < 100) {
                    caller.interrupt();
                }
            }));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void restoresThePhaseAndReasonOfANativeEncodingTimeout() throws Exception {
        Path source = fixture("source.mkv", TEST_PATTERN, false);
        byte[] sourceBytes = Files.readAllBytes(source);
        var files = new LocalBatchFiles();
        var plan = new PlanAv1Batch(files).plan(new BatchRequest(List.of(source), List.of(), Optional.empty(),
                false, "-av1"));
        Path stateDirectory = directory.resolve("state");
        var encoder = new Av1Encoder() {
            @Override
            public BigDecimal sampleScore(Path input, Duration duration, Path workDirectory, int crf) {
                return BigDecimal.valueOf(99);
            }

            @Override
            public void encode(Path input, Path candidate, int crf) throws IOException, InterruptedException {
                MediaCommands.run(candidate.getParent(), List.of("ffmpeg", "-v", "error", "-nostdin", "-re",
                        "-f", "lavfi", "-i", TEST_PATTERN, "-frames:v", "100", "-f", "null", "-"),
                        Duration.ofMillis(150));
            }
        };
        var runner = new ConvertAv1Batch(conversion(encoder), files);
        new DurableAv1Batch(runner, files, new Ffprobe(), new LocalBatchStore(stateDirectory))
                .start(plan, 95, update -> { });

        var restarted = new DurableAv1Batch(runner, files, new Ffprobe(), new LocalBatchStore(stateDirectory));
        var restored = restarted.restore().orElseThrow().updates().getFirst();

        assertEquals(State.FAILED, restored.state());
        var failure = assertInstanceOf(ConversionFailure.class, restored.error().orElseThrow());
        assertEquals(ConversionStage.ENCODING, failure.step());
        assertEquals(ConversionFailure.Reason.TIMEOUT, failure.reason());
        assertNull(failure.getCause());
        assertFalse(Files.exists(directory.resolve("source-av1.mkv")));
        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
    }

    @Test
    void analyzesDraftSourcesWithoutOpeningTheirDestinationsAndKeepsEvidenceSeparate() throws Exception {
        Path source = fixture("entrée caméra.mkv", TEST_PATTERN, true, FULL_VIDEO_SECONDS);
        Path blocked = fixture("entrée en conflit.mkv", TEST_PATTERN, false, FULL_VIDEO_SECONDS);
        Path output = Files.writeString(directory.resolve("entrée en conflit-av1.mkv"), "previous export");
        byte[] sourceBytes = Files.readAllBytes(source);
        byte[] blockedBytes = Files.readAllBytes(blocked);
        var files = new LocalBatchFiles();
        var planner = new PlanAv1Batch(files);
        var analyzer = new AnalyzeAv1Batch(conversion(new FfmpegAv1Encoder()), files);
        var stricterRecipe = new BatchRecipe(99, AudioMode.COPY, VideoTreatment.PRESERVE);
        var plan = planner.plan(new BatchRequest(List.of(source, blocked, source), List.of(), Optional.empty(),
                false, "-av1", Set.of(), Optional.empty(), 95, Set.of(),
                Map.of(blocked, new BatchRequest.RowOptions(stricterRecipe))));

        assertEquals(1, plan.readyCount());
        assertEquals(Problem.DESTINATION_EXISTS, plan.entries().get(1).problem().orElseThrow());
        assertEquals(Problem.DUPLICATE_SOURCE, plan.entries().get(2).problem().orElseThrow());
        var visited = new ArrayList<Integer>();
        var estimates = analyzer.analyze(plan, 95, AudioMode.COPY, visited::add);

        assertEquals(List.of(0, 1), visited);
        assertEquals(visited, estimates.stream().map(AnalyzeAv1Batch.Estimate::index).toList());
        assertEquals(List.of(95, 99), estimates.stream().map(AnalyzeAv1Batch.Estimate::targetVmaf).toList());
        var analysis = estimates.getFirst().analysis().orElseThrow();
        assertEquals(sourceBytes.length, analysis.sourceBytes());
        assertTrue(analysis.reachesSampleTarget());
        assertTrue(analysis.estimatedVideoBytes().orElseThrow() > 0);
        assertEquals(List.of(ConversionStage.VALIDATING, ConversionStage.SAMPLING), analysis.costs().stream().map(StageCost::step).toList());
        assertTrue(analysis.costs().stream().allMatch(cost -> !cost.elapsed().isZero()
                && cost.observedTemporaryBytes().orElseThrow() > 0));
        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        assertArrayEquals(blockedBytes, Files.readAllBytes(blocked));
        assertEquals("previous export", Files.readString(output));
        try (var contents = Files.list(directory)) {
            assertEquals(List.of(source, blocked, output).stream().sorted().toList(), contents.sorted().toList());
        }
    }

    @Test
    void estimatesQualifiedSilentMkvWithoutPublishingAndKeepsTheConversionGuards() throws Exception {
        Path silent = taggedH264Fixture("muette.mp4", TEST_PATTERN, "ultrafast", 12);
        Path compact = taggedH264Fixture("compacte.mp4", TEST_PATTERN, "veryslow", 44);
        Path pcm = directory.resolve("audio PCM.mkv");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-i", silent.toString(),
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000", "-t", "4", "-map", "0:v:0",
                "-map", "1:a:0", "-c:v", "copy", "-c:a", "pcm_s16le", pcm.toString()), Duration.ofSeconds(30));
        Path occupied = Files.writeString(directory.resolve("audio PCM-av1.mkv"), "previous export");
        var files = new LocalBatchFiles();
        var protectedHashes = new LinkedHashMap<Path, String>();
        for (Path protectedFile : List.of(silent, compact, pcm, occupied)) {
            protectedHashes.put(protectedFile, files.sha256(protectedFile));
        }

        var defaults = new BatchRecipe(97, AudioMode.AUTO, VideoTreatment.PRESERVE);
        var request = new BatchRequest(List.of(silent, compact, pcm), List.of(), Optional.empty(),
                false, "-av1", Set.of(), Optional.empty(), defaults, Set.of(), Map.of());
        var plan = new PlanAv1Batch(files).plan(request);
        assertEquals(Optional.of(Problem.DESTINATION_EXISTS), plan.entries().get(2).problem());
        var converter = conversion(new FfmpegAv1Encoder());
        var estimates = new AnalyzeAv1Batch(converter, files).analyze(plan, 97, AudioMode.AUTO, ignored -> { });

        assertEquals(List.of(0, 1, 2), estimates.stream().map(AnalyzeAv1Batch.Estimate::index).toList());
        var silentRange = assertInstanceOf(MkvSizeEstimate.Range.class,
                estimates.getFirst().analysis().orElseThrow().mkvSize());
        var compactRange = assertInstanceOf(MkvSizeEstimate.Range.class, estimates.get(1).analysis().orElseThrow().mkvSize());
        assertTrue(compactRange.minimumBytes() > Files.size(compact));
        assertEquals(MkvSizeEstimate.Unavailable.OUTSIDE_PROFILE, estimates.get(2).analysis().orElseThrow().mkvSize());
        assertDirectoryContainsOnly(silent, compact, pcm, occupied);

        var runner = new ConvertAv1Batch(converter, files);
        var batch = new DurableAv1Batch(runner, files, new Ffprobe(), new LocalBatchStore(directory.resolve("state")));
        batch.start(plan, 97, AudioMode.AUTO, ignored -> { });
        var updates = batch.restore().orElseThrow().updates();
        assertEquals(List.of(State.PUBLISHED, State.REJECTED), updates.stream().map(Update::state).toList());
        var published = updates.getFirst().result().orElseThrow();
        assertEquals("muette-av1.mkv", published.destination().getFileName().toString());
        assertTrue(published.outputAudioCodec().isEmpty());
        assertTrue(published.candidateBytes() < published.sourceBytes());
        assertTrue(silentRange.minimumBytes() <= published.candidateBytes()
                && published.candidateBytes() <= silentRange.maximumBytes());
        var measured = VmafScorer.measure(silent, published.destination(), directory, Coverage.FULL_FILE, Duration.ofMinutes(1));
        assertEquals(25L * FULL_VIDEO_SECONDS, measured.frameCount());
        assertEquals(0, measured.measurement().score().compareTo(published.vmafScore().orElseThrow()));
        assertTrue(measured.measurement().score().compareTo(BigDecimal.valueOf(97)) >= 0);
        var rejected = updates.get(1).result().orElseThrow();
        if (rejected.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(97)) < 0) {
            assertEquals("BELOW_QUALITY_TARGET", rejected.rejectionCode().orElseThrow());
        } else {
            assertEquals("NO_SIZE_GAIN", rejected.rejectionCode().orElseThrow());
            assertTrue(rejected.candidateBytes() >= rejected.sourceBytes());
        }
        assertDirectoryContainsOnly(silent, compact, pcm, occupied, directory.resolve("muette-av1.mkv"),
                directory.resolve("state"));
        for (var entry : protectedHashes.entrySet()) {
            assertEquals(entry.getValue(), files.sha256(entry.getKey()), entry.getKey()::toString);
        }
    }

    @Test
    void restoresARealConversionAndExportsBothMeasuredScopesWithoutMediaPaths() throws Exception {
        Path source = fixture("source privée.mkv", TEST_PATTERN, true, FULL_VIDEO_SECONDS);
        byte[] sourceBytes = Files.readAllBytes(source);
        Path export = directory.resolve("essais.csv");
        var files = new LocalBatchFiles();
        var state = directory.resolve("état");
        var plan = new PlanAv1Batch(files).plan(new BatchRequest(List.of(source), List.of(), Optional.empty(),
                false, "-av1"));
        var runner = new ConvertAv1Batch(conversion(new FfmpegAv1Encoder()), files);

        var updates = new ArrayList<Update>();
        new DurableAv1Batch(runner, files, new Ffprobe(), new LocalBatchStore(state)).start(plan, 97, updates::add);
        var restarted = new DurableAv1Batch(runner, files, new Ffprobe(), new LocalBatchStore(state));
        var restored = restarted.restore().orElseThrow();
        var report = restored.updates().getFirst().result().orElseThrow();
        restarted.export(export);

        assertTrue(report.published());
        assertTrue(report.candidateBytes() < sourceBytes.length);
        assertTrue(report.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(97)) >= 0);
        var receipt = report.publicationReceipt().orElseThrow();
        assertEquals(updates.getLast().result().orElseThrow().publicationReceipt(), report.publicationReceipt());
        assertEquals("vmaf_v0.6.1", receipt.modelVersion());
        assertEquals(Coverage.FULL_FILE, receipt.coverage());
        assertEquals(25L * FULL_VIDEO_SECONDS, receipt.expectedFrames());
        assertEquals(receipt.expectedFrames(), receipt.measuredFrames());
        assertEquals("svt-av1-420-lp4-v1", receipt.recipe().encoderRecipeId().orElseThrow());
        assertEquals(1, restored.outcome().overall().quality().proofComplete());
        assertEquals(List.of(ConversionStage.VALIDATING, ConversionStage.SAMPLING, ConversionStage.ENCODING, ConversionStage.VERIFYING, ConversionStage.PUBLISHING),
                report.costs().stream().map(StageCost::step).toList());
        assertTrue(report.costs().stream().allMatch(cost -> !cost.elapsed().isZero()
                && cost.observedTemporaryBytes().orElseThrow() >= 0));
        for (ConversionStage step : List.of(ConversionStage.ENCODING, ConversionStage.VERIFYING)) {
            var measured = updates.stream().filter(update -> update.step().orElse(null) == step
                    && update.progress().isPresent()).toList();
            assertFalse(measured.isEmpty());
            var attempts = measured.stream().map(update -> update.attempt().orElseThrow()).distinct().toList();
            assertTrue(attempts.size() <= 4);
            assertEquals(IntStream.rangeClosed(1, attempts.size()).boxed().toList(), attempts);
            for (int attempt : attempts) {
                var last = measured.stream().filter(update -> update.attempt().orElseThrow() == attempt)
                        .reduce((first, second) -> second).orElseThrow();
                assertEquals(1.0, last.progress().orElseThrow());
            }
        }
        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        String csv = Files.readString(export);
        assertTrue(csv.contains("\"target_vmaf\""));
        assertTrue(csv.contains("\"EXCERPTS\""));
        assertTrue(csv.contains("\"FULL_FILE\""));
        assertTrue(csv.contains("\"100\""));
        assertTrue(csv.contains("\"ffv1\""));
        assertTrue(csv.contains(report.vmafScore().orElseThrow().toPlainString()));
        assertFalse(csv.contains(source.getFileName().toString()));
        assertFalse(csv.contains(report.destination().getFileName().toString()));
        assertFalse(csv.contains(files.sha256(source)));
    }

    @Test
    void previewsAndRunsAFolderBatchWithIndependentResultsAndSafePublication() throws Exception {
        Path imported = Files.createDirectory(directory.resolve("Vacances"));
        Path day1 = Files.createDirectory(imported.resolve("Jour 1"));
        Path day2 = Files.createDirectories(imported.resolve("Jour 2").resolve("Carte 1"));
        Path unavailable = directory.resolve("Disque absent");
        Path output = Files.createDirectory(imported.resolve("Exports"));
        Path previous = Files.writeString(output.resolve("export précédent.mkv"), "Previous export");
        Path first = Files.move(fixture("fixture.mkv", TEST_PATTERN, true, FULL_VIDEO_SECONDS),
                day1.resolve("1 été.mkv"));
        Path collisionSource = Files.copy(first, day1.resolve("2 collision.mkv"));
        Path refused = day1.resolve("3 audio seul.mkv");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-f", "lavfi", "-i",
                "sine=frequency=440:sample_rate=48000", "-t", "1", "-c:a", "pcm_s16le", refused.toString()),
                Duration.ofSeconds(30));
        Path last = Files.copy(first, day2.resolve(first.getFileName()));
        byte[] sourceBytes = Files.readAllBytes(first);
        byte[] refusedBytes = Files.readAllBytes(refused);
        byte[] existingBytes = {41, 12, 31};
        Path firstOutput = output.resolve("Jour 1").resolve("1 été-léger.mkv");
        Path conflictingOutput = output.resolve("Jour 1").resolve("2 collision-léger.mkv");
        Path refusedOutput = output.resolve("Jour 1").resolve("3 audio seul-léger.mkv");
        Path lastOutput = output.resolve("Jour 2").resolve("Carte 1").resolve("1 été-léger.mkv");
        var files = new LocalBatchFiles();
        var request = new BatchRequest(List.of(),
                List.of(new BatchRequest.Folder(imported, true), new BatchRequest.Folder(unavailable, true)),
                Optional.of(output), true, "-léger");
        var progress = new ArrayList<ScanProgress>();

        var preview = new PlanAv1Batch(files).plan(request, progress::add);
        var plan = preview.plan();

        assertEquals(List.of(new ScanIssue(output, ScanIssue.Reason.OUTPUT_DIRECTORY),
                new ScanIssue(unavailable, ScanIssue.Reason.UNAVAILABLE)), preview.issues());
        assertEquals(new ScanProgress(5, 4, 4), progress.getLast());
        assertEquals(4, plan.readyCount());
        assertEquals(List.of(firstOutput, conflictingOutput, refusedOutput, lastOutput),
                plan.entries().stream().map(entry -> entry.destination().orElseThrow()).toList());
        assertFalse(Files.exists(firstOutput.getParent()), "Preview must be read-only");
        assertFalse(Files.exists(lastOutput.getParent()), "Preview must be read-only");
        var completed = new LinkedHashMap<Path, Update>();
        var collisionInjected = new AtomicBoolean();
        var observedStages = new java.util.HashSet<ConversionStage>();
        new ConvertAv1Batch(conversion(new FfmpegAv1Encoder()), files).run(plan, 97, update -> {
            Path source = plan.entries().get(update.index()).source();
            if (source.equals(first)) {
                update.attemptDetails().flatMap(value -> value.invocation()).ifPresent(invocation -> {
                    assertEquals(Encoder.SVT_AV1, invocation.encoder());
                    assertTrue(invocation.qualitySetting().isPresent());
                    observedStages.add(update.step().orElseThrow());
                });
            }
            if (source.equals(collisionSource)
                    && update.step().filter(step -> step == ConversionStage.PUBLISHING).isPresent()
                    && collisionInjected.compareAndSet(false, true)) {
                try {
                    Files.write(conflictingOutput, existingBytes, StandardOpenOption.CREATE_NEW);
                } catch (IOException error) {
                    throw new UncheckedIOException(error);
                }
            }
            if (update.state() != State.RUNNING) {
                completed.put(source, update);
            }
        });

        assertTrue(observedStages.containsAll(Set.of(ConversionStage.SAMPLING, ConversionStage.ENCODING, ConversionStage.VERIFYING)));
        assertTrue(collisionInjected.get(), "Collision must be injected exactly once despite progress snapshots");
        assertEquals(List.of(first, collisionSource, refused, last), List.copyOf(completed.keySet()));
        assertEquals(List.of(State.PUBLISHED, State.CONFLICT, State.REJECTED, State.PUBLISHED),
                completed.values().stream().map(Update::state).toList());
        for (Path source : List.of(first, last)) {
            var result = completed.get(source).result().orElseThrow();
            assertEquals(97, result.targetVmaf());
            assertTrue(Files.size(result.destination()) < sourceBytes.length);
            var fullVideo = VmafScorer.measure(source, result.destination(), directory, Coverage.FULL_FILE,
                    Duration.ofMinutes(1));
            assertEquals(25L * FULL_VIDEO_SECONDS, fullVideo.frameCount());
            var measured = fullVideo.measurement().score();
            assertTrue(measured.compareTo(BigDecimal.valueOf(97)) >= 0);
            assertEquals(0, measured.compareTo(result.vmafScore().orElseThrow()));
        }
        for (Path source : List.of(first, collisionSource, last)) {
            assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        }
        assertArrayEquals(refusedBytes, Files.readAllBytes(refused));
        assertArrayEquals(existingBytes, Files.readAllBytes(conflictingOutput));
        assertEquals("Previous export", Files.readString(previous));
        assertFalse(Files.exists(refusedOutput));
        try (var contents = Files.walk(output)) {
            assertEquals(List.of(output, previous, firstOutput.getParent(), firstOutput, conflictingOutput,
                            lastOutput.getParent().getParent(), lastOutput.getParent(), lastOutput).stream()
                            .sorted().toList(),
                    contents.sorted().toList());
        }
    }

    @ParameterizedTest(name = "{0} points VMAF")
    @ValueSource(ints = {95, 97, 99})
    void publishesSmallerVerifiedAv1WithCopiedAudioAndPreservesTheOriginal(int target) throws Exception {
        Path source = fixture("entrée [originale].mkv", TEST_PATTERN, true, FULL_VIDEO_SECONDS);
        byte[] sourceBytes = Files.readAllBytes(source);
        Path destination = directory.resolve("sortie AV1.mkv");

        var result = convertFromReusedInventory(source, destination, target, Set.of(), new FfmpegAv1Encoder());

        assertTrue(result.published(), () -> result.rejectionCode() + " at " + result.vmafScore());
        assertEquals(target, result.targetVmaf());
        var reportedScore = result.vmafScore().orElseThrow();
        assertTrue(reportedScore.compareTo(BigDecimal.valueOf(target)) >= 0);
        assertTrue(Files.size(destination) < sourceBytes.length);
        assertEquals(Files.size(destination), result.candidateBytes());
        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        String codecs = MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-show_entries",
                "stream=codec_name", "-of", "csv=p=0", destination.toString()), Duration.ofSeconds(15));
        assertEquals(List.of("av1", "pcm_s16le"), codecs.lines().toList());
        assertEquals(audioHash(source), audioHash(destination));
        assertDirectoryContainsOnly(source, destination, directory.resolve("state"));

        var fullVideo = VmafScorer.measure(source, destination, directory, Coverage.FULL_FILE, Duration.ofMinutes(1));
        assertEquals(25L * FULL_VIDEO_SECONDS, fullVideo.frameCount());
        assertEquals(0, reportedScore.compareTo(fullVideo.measurement().score()));
        assertDirectoryContainsOnly(source, destination, directory.resolve("state"));
    }

    @ParameterizedTest(name = "{0} points VMAF")
    @ValueSource(ints = {95, 97, 99})
    void refusesToReplaceAFileCreatedDuringTheConversion(int target) throws Exception {
        Path source = fixture("source.mkv", TEST_PATTERN, false, FULL_VIDEO_SECONDS);
        byte[] sourceBytes = Files.readAllBytes(source);
        Path destination = directory.resolve("déjà présent.mkv");
        byte[] existingBytes = {41, 12, 31};

        assertThrows(FileAlreadyExistsException.class,
                () -> conversion(new FfmpegAv1Encoder()).convert(source, destination, target, step -> {
                    if (step == ConversionStage.PUBLISHING) {
                        try {
                            Files.write(destination, existingBytes, StandardOpenOption.CREATE_NEW);
                        } catch (IOException error) {
                            throw new UncheckedIOException(error);
                        }
                    }
                }));

        assertArrayEquals(existingBytes, Files.readAllBytes(destination));
        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        assertDirectoryContainsOnly(source, destination);
    }

    @Test
    void rejectsACandidateWhenTheFullVideoScoresBelowTheTarget() throws Exception {
        Path source = taggedH264Fixture("source.mp4", TEST_PATTERN, "ultrafast", 12);
        Path unrelated = taggedH264Fixture("image uniforme.mp4", "color=c=gray:size=320x180:rate=25", "ultrafast", 12);
        Path destination = directory.resolve("rejetée.mkv");
        var files = new LocalBatchFiles();
        String sourceHash = files.sha256(source);
        String unrelatedHash = files.sha256(unrelated);
        var encoder = new FfmpegAv1Encoder();
        var preview = reusedPreview(files, source, destination, 97, Set.of(unrelated));
        var analysis = new AnalyzeAv1Batch(conversion(encoder), files)
                .analyze(preview.plan(), 97, AudioMode.COPY, ignored -> { }).getFirst().analysis().orElseThrow();
        assertInstanceOf(MkvSizeEstimate.Range.class, analysis.mkvSize());
        assertTrue(analysis.workspaceEvidence().orElseThrow().preparedBytes() > 0);
        assertDirectoryContainsOnly(source, unrelated);

        Av1Encoder misleadingExcerpts = new Av1Encoder() {
            @Override
            public BigDecimal sampleScore(Path input, Duration duration, Path workDirectory, int crf) {
                return crf == 14 ? BigDecimal.valueOf(100) : BigDecimal.ZERO;
            }

            @Override
            public void encode(Path input, Path candidate, int crf) throws IOException, InterruptedException {
                encoder.encode(unrelated, candidate, crf);
            }
        };

        var update = runPreview(files, preview, misleadingExcerpts).getFirst();
        assertEquals(State.REJECTED, update.state());
        var result = update.result().orElseThrow();

        assertEquals("BELOW_QUALITY_TARGET", result.rejectionCode().orElseThrow());
        assertTrue(result.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(97)) < 0);
        assertFalse(Files.exists(destination));
        assertEquals(sourceHash, files.sha256(source));
        assertEquals(unrelatedHash, files.sha256(unrelated));
        assertDirectoryContainsOnly(source, unrelated, directory.resolve("state"));
    }

    @Test
    void refusesToPublishAnEquallySizedCandidateEvenWithExcellentFullVideoQuality() throws Exception {
        Path fixture = fixture("fixture.mkv", TEST_PATTERN, false);
        Path source = directory.resolve("original AV1.mkv");
        new FfmpegAv1Encoder().encode(fixture, source, 24);
        byte[] sourceBytes = Files.readAllBytes(source);
        Path destination = directory.resolve("identical.mkv");
        Av1Encoder sameCandidate = new Av1Encoder() {
            @Override
            public BigDecimal sampleScore(Path input, Duration duration, Path workDirectory, int crf) {
                return BigDecimal.valueOf(100);
            }

            @Override
            public void encode(Path input, Path candidate, int crf) throws IOException {
                Files.copy(input, candidate);
            }
        };

        var result = convertFromReusedInventory(source, destination, 97, Set.of(fixture), sameCandidate);

        assertEquals("NO_SIZE_GAIN", result.rejectionCode().orElseThrow());
        assertTrue(result.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(97)) >= 0);
        assertEquals(result.sourceBytes(), result.candidateBytes());
        assertFalse(Files.exists(destination));
        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        assertDirectoryContainsOnly(fixture, source, directory.resolve("state"));
    }

    @Test
    void rechecksTheSourceIdentityAndTheDestinationAfterReusingTheDraft() throws Exception {
        Path imported = Files.createDirectory(directory.resolve("import"));
        Path replaced = fixture("import/1 source.mkv", TEST_PATTERN, false);
        Path conflicted = fixture("import/2 source.mkv", TEST_PATTERN, false);
        var files = new LocalBatchFiles();
        String originalSha = files.sha256(replaced);
        String conflictedSha = files.sha256(conflicted);
        var folder = List.of(new BatchRequest.Folder(imported, false));
        var initial = new BatchRequest(List.of(), folder, Optional.of(directory), false, "-first")
                .withContentSearch(true);
        var edited = new BatchRequest(List.of(), folder, Optional.of(directory), false, "-edited",
                Set.of(), Optional.empty(), 97).withContentSearch(true);
        var preview = replan(files, initial, edited);
        assertEquals(2, preview.plan().readyCount());

        Path saved = Files.move(replaced, directory.resolve("original sauvegardé.mkv"));
        Files.writeString(replaced, "replacement at the same path");
        Path occupied = Files.writeString(directory.resolve("2 source-edited.mkv"), "previous export");
        String replacementSha = files.sha256(replaced);
        String occupiedSha = files.sha256(occupied);

        var updates = runPreview(files, preview, new FfmpegAv1Encoder());

        assertEquals(List.of(State.FAILED, State.CONFLICT), updates.stream().map(Update::state).toList());
        var failure = assertInstanceOf(ConversionPreflightException.class, updates.getFirst().error().orElseThrow());
        assertEquals(ConversionPreflightException.Reason.SOURCE_CHANGED, failure.reason());
        assertInstanceOf(FileAlreadyExistsException.class, updates.getLast().error().orElseThrow());
        assertFalse(Files.exists(directory.resolve("1 source-edited.mkv")));
        assertEquals(originalSha, files.sha256(saved));
        assertEquals(replacementSha, files.sha256(replaced));
        assertEquals(conflictedSha, files.sha256(conflicted));
        assertEquals(occupiedSha, files.sha256(occupied));
    }

    @Test
    void opensACollectionThroughNormalApprovalAndRemovesOnlyItsDefinition() throws Exception {
        Path imported = Files.createDirectory(directory.resolve("collection"));
        Path output = Files.createDirectory(directory.resolve("sorties"));
        Path state = directory.resolve("state");
        var saved = new LocalFolderCollections(Optional.of(state)).create("Vidéos été", List.of(imported), true, true);
        Path good = Files.move(fixture("collection/1 source.mkv", TEST_PATTERN, true, FULL_VIDEO_SECONDS),
                imported.resolve("1 source sans extension"));
        Path missed = fixture("collection/2 score insuffisant.mkv", TEST_PATTERN, false);
        Path reference = fixture("référence.mkv", TEST_PATTERN, false);
        Path equal = imported.resolve("3 sans gain.mkv");
        var encoder = new FfmpegAv1Encoder();
        encoder.encode(reference, equal, 24);
        Path changed = fixture("collection/4 remplaçable.mkv", TEST_PATTERN, false);
        Path conflict = fixture("collection/5 conflit.mkv", TEST_PATTERN, false);
        Path flat = fixture("image uniforme.mkv", "color=c=gray:size=320x180:rate=25", false);

        var opened = new LocalFolderCollections(Optional.of(state)).list().getFirst();
        assertEquals(saved.id(), opened.id());
        var request = new BatchRequest(List.of(), opened.imports(), Optional.of(output), false, "-av1",
                Set.of(), Optional.empty(), 97).withContentSearch(opened.contentSearch());
        var files = new LocalBatchFiles();
        var planner = new PlanAv1Batch(files, new FfprobeDiscovery());
        var preview = planner.plan(request, ignored -> { });
        assertEquals(List.of(good, missed, equal, changed, conflict),
                preview.plan().entries().stream().map(entry -> entry.source()).toList());
        assertEquals(5, preview.plan().readyCount());
        assertEquals(5, preview.discovery().probesStarted());

        Path parked = Files.move(changed, directory.resolve("original déplacé.mkv"));
        Files.writeString(changed, "replacement at the same path");
        Path occupied = Files.writeString(output.resolve("5 conflit-av1.mkv"), "previous export");
        var protectedHashes = new LinkedHashMap<Path, String>();
        for (Path protectedFile : List.of(good, missed, equal, parked, changed, conflict, occupied)) {
            protectedHashes.put(protectedFile, files.sha256(protectedFile));
        }

        var controlled = controlledCandidates(encoder, flat, missed.toRealPath(), equal.toRealPath());
        var runner = new ConvertAv1Batch(conversion(controlled), files);
        var batch = new DurableAv1Batch(runner, files, new Ffprobe(), new LocalBatchStore(state));
        var recipe = preview.defaultRecipe();
        batch.start(preview.plan(), recipe.targetVmaf(), recipe.audioMode(), recipe.videoTreatment(), ignored -> { });
        var approved = batch.restore().orElseThrow();
        var updates = approved.updates();
        assertEquals(List.of(State.PUBLISHED, State.REJECTED, State.REJECTED, State.FAILED, State.CONFLICT),
                updates.stream().map(Update::state).toList());
        var result = updates.getFirst().result().orElseThrow();
        assertTrue(result.candidateBytes() < result.sourceBytes());
        var verified = VmafScorer.measure(good, result.destination(), directory, Coverage.FULL_FILE, Duration.ofMinutes(1));
        assertEquals(25L * FULL_VIDEO_SECONDS, verified.frameCount());
        assertEquals(0, verified.measurement().score().compareTo(result.vmafScore().orElseThrow()));
        assertTrue(verified.measurement().score().compareTo(BigDecimal.valueOf(97)) >= 0);
        var lowQuality = updates.get(1).result().orElseThrow();
        assertEquals("BELOW_QUALITY_TARGET", lowQuality.rejectionCode().orElseThrow());
        assertTrue(lowQuality.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(97)) < 0);
        var noGain = updates.get(2).result().orElseThrow();
        assertEquals("NO_SIZE_GAIN", noGain.rejectionCode().orElseThrow());
        assertEquals(noGain.sourceBytes(), noGain.candidateBytes());
        assertTrue(noGain.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(97)) >= 0);
        var replaced = assertInstanceOf(ConversionPreflightException.class, updates.get(3).error().orElseThrow());
        assertEquals(ConversionPreflightException.Reason.SOURCE_CHANGED, replaced.reason());
        assertInstanceOf(FileAlreadyExistsException.class, updates.getLast().error().orElseThrow());
        try (var outputs = Files.list(output)) {
            assertEquals(Set.of("1 source sans extension-av1.mkv", "5 conflit-av1.mkv"),
                    Set.copyOf(outputs.map(path -> path.getFileName().toString()).toList()));
        }

        protectedHashes.put(result.destination(), files.sha256(result.destination()));
        try (var records = Files.list(state)) {
            for (Path record : records.filter(Av1ConversionIntegrationTest::durableBatchRecord).toList()) {
                protectedHashes.put(record, files.sha256(record));
            }
        }
        assertTrue(protectedHashes.containsKey(state.resolve("batch.properties")));
        assertTrue(protectedHashes.keySet().stream().anyMatch(path -> path.getFileName().toString().startsWith("row-")));
        var collections = new LocalFolderCollections(Optional.of(state));
        assertEquals(opened, collections.list().getFirst());
        var reopened = planner.plan(request, ignored -> { });
        assertEquals(Optional.of(Problem.DESTINATION_EXISTS), reopened.plan().entries().getFirst().problem());
        assertEquals(Optional.of(Problem.SOURCE_CONTENT_UNREADABLE), reopened.plan().entries().get(3).problem());
        collections.remove(saved.id());

        assertTrue(new LocalFolderCollections(Optional.of(state)).list().isEmpty());
        assertEquals(approved.id(), batch.restore().orElseThrow().id());
        for (var entry : protectedHashes.entrySet()) {
            assertEquals(entry.getValue(), files.sha256(entry.getKey()), entry.getKey()::toString);
        }
    }

    @Test
    void excludesAReopenedCollectionsVerifiedOutputFromTheNextExecutionOrder() throws Exception {
        Path imported = Files.createDirectory(directory.resolve("collection"));
        Path state = directory.resolve("state");
        Path original = fixture("collection/source.mkv", TEST_PATTERN, false, FULL_VIDEO_SECONDS);
        new LocalFolderCollections(Optional.of(state)).create("Vidéos été", List.of(imported), true, true);
        var files = new LocalBatchFiles();
        String originalSha = files.sha256(original);
        var store = new LocalBatchStore(state);
        var planner = new PlanAv1Batch(files, new FfprobeDiscovery(), store);
        var runner = new ConvertAv1Batch(conversion(new FfmpegAv1Encoder()), files);
        var batch = new DurableAv1Batch(runner, files, new Ffprobe(), store);
        var collection = new LocalFolderCollections(Optional.of(state)).list().getFirst();
        var request = new BatchRequest(List.of(), collection.imports(), Optional.empty(), false, "-av1",
                Set.of(), Optional.empty(), 97).withContentSearch(collection.contentSearch());

        var initial = planner.plan(request, ignored -> { });
        assertEquals(1, initial.plan().readyCount());
        assertTrue(initial.verifiedOutputs().isEmpty());
        batch.start(initial.plan(), 97, ignored -> { });
        var first = batch.restore().orElseThrow();
        assertEquals(State.PUBLISHED, first.updates().getFirst().state());
        var published = first.updates().getFirst().result().orElseThrow();
        Path oldOutput = imported.resolve("source-av1.mkv");
        assertEquals(oldOutput.toRealPath(), published.destination());
        String outputSha = files.sha256(oldOutput);

        var active = planner.plan(request, ignored -> { });
        assertEquals(Set.of(oldOutput), active.verifiedOutputs());
        var confirmed = active.plan().entries().stream().filter(entry -> entry.source().equals(oldOutput))
                .findFirst().orElseThrow();
        assertTrue(confirmed.ready());
        assertEquals("source-av1-av1.mkv", confirmed.destination().orElseThrow().getFileName().toString());

        batch.archive(first.id());
        Path newSource = Files.copy(original, imported.resolve("arrivée.mkv"));
        Path conflictSource = Files.copy(original, imported.resolve("conflit.mkv"));
        assertEquals(collection, new LocalFolderCollections(Optional.of(state)).list().getFirst());
        var reopened = planner.plan(request, ignored -> { });
        assertEquals(Set.of(oldOutput), reopened.verifiedOutputs());
        var selected = planner.plan(request.withExcludedVerifiedOutputs(reopened.verifiedOutputs()),
                Optional.of(reopened.inventory()), ignored -> {
                    throw new AssertionError("Excluding a verified output must reuse discovery");
                });
        var excluded = selected.plan().entries().stream().filter(entry -> entry.source().equals(oldOutput))
                .findFirst().orElseThrow();
        assertEquals(Optional.of(Problem.VERIFIED_OUTPUT_EXCLUDED), excluded.problem());
        assertEquals(List.of(newSource, conflictSource), selected.plan().entries().stream()
                .filter(entry -> entry.ready()).map(entry -> entry.source()).toList());

        Path occupied = Files.writeString(imported.resolve("conflit-av1.mkv"), "previous export");
        String occupiedSha = files.sha256(occupied);
        batch.start(selected.plan(), 97, ignored -> { });
        var approved = batch.restore().orElseThrow();
        assertEquals(selected.plan(), approved.plan());
        assertEquals(List.of(newSource, conflictSource), approved.executionOrder().stream()
                .map(index -> approved.plan().entries().get(index).source()).toList());
        assertEquals(List.of(State.PUBLISHED, State.CONFLICT), approved.updates().stream().map(Update::state).toList());
        assertInstanceOf(FileAlreadyExistsException.class, approved.updates().getLast().error().orElseThrow());

        var freshOutput = approved.updates().getFirst().result().orElseThrow();
        var verified = VmafScorer.measure(newSource, freshOutput.destination(), directory, Coverage.FULL_FILE,
                Duration.ofMinutes(1));
        assertEquals(25L * FULL_VIDEO_SECONDS, verified.frameCount());
        assertTrue(verified.measurement().score().compareTo(BigDecimal.valueOf(97)) >= 0);
        assertEquals(0, verified.measurement().score().compareTo(freshOutput.vmafScore().orElseThrow()));
        assertTrue(freshOutput.candidateBytes() < freshOutput.sourceBytes());
        assertEquals(first, batch.restoreArchived(first.id()));
        assertFalse(Files.exists(imported.resolve("source-av1-av1.mkv")));
        assertEquals(originalSha, files.sha256(original));
        assertEquals(originalSha, files.sha256(newSource));
        assertEquals(originalSha, files.sha256(conflictSource));
        assertEquals(outputSha, files.sha256(oldOutput));
        assertEquals(occupiedSha, files.sha256(occupied));
    }

    @Test
    void refusesPlaylistInputWhoseVideoIsOutsideTheSelectedFile() throws Exception {
        Path video = fixture("clip.mkv", TEST_PATTERN, false);
        Path playlist = directory.resolve("playlist.ffconcat");
        Files.writeString(playlist, "ffconcat version 1.0\nfile 'clip.mkv'\n");
        Path destination = directory.resolve("sortie.mkv");

        IOException error = assertThrows(IOException.class,
                () -> conversion(new FfmpegAv1Encoder()).convert(playlist, destination, step -> { }));

        assertTrue(error.getMessage().contains("whitelist"), error::getMessage);
        assertFalse(Files.exists(destination));
        assertDirectoryContainsOnly(video, playlist);
    }

    @ParameterizedTest
    @CsvSource({"crop=96:64, DIMENSIONS_CHANGED", "setparams=color_primaries=bt2020, COLOR_CHANGED"})
    void distinguishesAChangeInDecodedFramesFromATimelineChange(String filter, PublicationDecision reason)
            throws Exception {
        Path source = fixture("source.mkv", "testsrc2=size=128x64:rate=25", false);
        byte[] sourceBytes = Files.readAllBytes(source);
        encodeSegment(source, "first.mkv", "null");
        encodeSegment(source, "second.mkv", filter);
        Path segments = directory.resolve("segments.txt");
        Files.writeString(segments, "file first.mkv\nfile second.mkv\n");
        Path candidate = directory.resolve("joined.mkv");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-f", "concat",
                "-safe", "1", "-i", segments.toString(), "-map", "0:v:0", "-c", "copy", candidate.toString()),
                Duration.ofSeconds(30));

        var workingDirectory = Files.createDirectory(directory.resolve("verification"));
        var evidence = new FfmpegAv1Verifier().verify(source, candidate, workingDirectory);

        assertEquals(reason, PublicationPolicy.assess(QualityTarget.VMAF_95, evidence));
        assertTrue(evidence.measurement().isEmpty());
        assertArrayEquals(sourceBytes, Files.readAllBytes(source));
    }

    private void encodeSegment(Path source, String filename, String filter) throws IOException, InterruptedException {
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-i", source.toString(),
                "-frames:v", "5", "-vf", filter, "-c:v", "libaom-av1", "-cpu-used", "8", "-crf", "20",
                "-threads", "2", directory.resolve(filename).toString()), Duration.ofSeconds(30));
    }

    private static ConvertAv1 conversion(Av1Encoder encoder) {
        return new ConvertAv1(encoder, new FfmpegAv1Verifier(), new LocalConversionWorkspace(), new FfmpegToolsProbe());
    }

    private static Av1Encoder controlledCandidates(FfmpegAv1Encoder encoder, Path flat, Path missed, Path equal) {
        return new Av1Encoder() {
            @Override
            public BigDecimal sampleScore(Path input, Duration duration, Path workDirectory, int crf)
                    throws IOException, InterruptedException {
                return input.equals(missed) || input.equals(equal) ? BigDecimal.valueOf(100)
                        : encoder.sampleScore(input, duration, workDirectory, crf);
            }

            @Override
            public void encode(Path input, Path candidate, int crf) throws IOException, InterruptedException {
                if (input.equals(equal)) {
                    Files.copy(input, candidate);
                } else {
                    encoder.encode(input.equals(missed) ? flat : input, candidate, crf);
                }
            }
        };
    }

    private static boolean durableBatchRecord(Path path) {
        String name = path.getFileName().toString();
        return "batch.properties".equals(name) || name.startsWith("row-") || name.startsWith("attempt-");
    }

    private Av1ConversionResult convertFromReusedInventory(Path source, Path destination, int target,
                                                           Set<Path> excluded, Av1Encoder encoder) throws Exception {
        var files = new LocalBatchFiles();
        var preview = reusedPreview(files, source, destination, target, excluded);
        var result = runPreview(files, preview, encoder).getFirst().result().orElseThrow();
        assertEquals(target, result.targetVmaf());
        return result;
    }

    private PlanAv1Batch.ImportResult reusedPreview(LocalBatchFiles files, Path source, Path destination, int target,
                                                    Set<Path> excluded) throws IOException, InterruptedException {
        var folder = List.of(new BatchRequest.Folder(source.getParent(), false));
        var initial = new BatchRequest(List.of(), folder, Optional.empty(), false, "-first", excluded)
                .withContentSearch(true);
        String name = destination.getFileName().toString();
        var edited = new BatchRequest(List.of(), folder, Optional.empty(), false, "", excluded,
                Optional.of(name.substring(0, name.lastIndexOf('.'))), target).withContentSearch(true);
        var preview = replan(files, initial, edited);
        var entries = preview.plan().entries();
        assertEquals(1, entries.size());
        var entry = entries.getFirst();
        assertEquals(source, entry.source());
        assertEquals(destination.getParent().toRealPath().resolve(destination.getFileName()),
                entry.destination().orElseThrow());
        assertTrue(entry.ready());
        return preview;
    }

    private static PlanAv1Batch.ImportResult replan(LocalBatchFiles files, BatchRequest initial, BatchRequest edited)
            throws InterruptedException {
        var planner = new PlanAv1Batch(files, new FfprobeDiscovery());
        var scanned = planner.plan(initial, ignored -> { });
        assertTrue(scanned.discovery().probesStarted() > 0);
        return planner.plan(edited, Optional.of(scanned.inventory()), ignored -> {
            throw new AssertionError("Editing the recipe must reuse the inventory");
        });
    }

    private List<Update> runPreview(LocalBatchFiles files, PlanAv1Batch.ImportResult preview, Av1Encoder encoder)
            throws IOException, InterruptedException {
        var runner = new ConvertAv1Batch(conversion(encoder), files);
        var batch = new DurableAv1Batch(runner, files, new Ffprobe(), new LocalBatchStore(directory.resolve("state")));
        var recipe = preview.defaultRecipe();
        batch.start(preview.plan(), recipe.targetVmaf(), recipe.audioMode(), recipe.videoTreatment(), ignored -> { });
        return batch.restore().orElseThrow().updates();
    }

    private Path fixture(String filename, String pattern, boolean audio) throws Exception {
        return fixture(filename, pattern, audio, 2);
    }

    private Path taggedH264Fixture(String filename, String pattern, String preset, int crf)
            throws IOException, InterruptedException {
        Path source = directory.resolve(filename);
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-f", "lavfi", "-i", pattern,
                "-t", Integer.toString(FULL_VIDEO_SECONDS), "-vf",
                "setparams=range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709,setsar=1",
                "-c:v", "libx264", "-preset", preset, "-crf", Integer.toString(crf), "-bf", "0", "-threads", "1",
                "-pix_fmt", "yuv420p", "-color_range", "tv", "-colorspace", "bt709", "-color_trc", "bt709",
                "-color_primaries", "bt709", "-chroma_sample_location", "left", "-an", "-movflags", "+faststart",
                source.toString()), Duration.ofSeconds(30));
        return source;
    }

    private Path fixture(String filename, String pattern, boolean audio, int durationSeconds) throws Exception {
        Path source = directory.resolve(filename);
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-f", "lavfi", "-i", pattern));
        if (audio) {
            command.addAll(List.of("-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000", "-c:a", "pcm_s16le"));
        }
        command.addAll(List.of("-t", Integer.toString(durationSeconds), "-vf", "setsar=1", "-c:v", "ffv1", "-pix_fmt", "yuv420p",
                "-color_range", "tv", "-colorspace", "bt709", "-color_trc", "bt709", "-color_primaries", "bt709",
                "-chroma_sample_location", "left", source.toString()));
        Process ffmpeg = new ProcessBuilder(command).inheritIO().start();
        try {
            assertTrue(ffmpeg.waitFor(30, TimeUnit.SECONDS), "Synthetic video generation timed out");
            assertEquals(0, ffmpeg.exitValue(), "Could not generate the synthetic video");
        } finally {
            if (ffmpeg.isAlive()) {
                ffmpeg.destroyForcibly();
            }
        }
        return source;
    }

    private String audioHash(Path file) throws IOException, InterruptedException {
        return MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-i", file.toString(),
                "-map", "0:a:0", "-c:a", "copy", "-f", "hash", "-hash", "sha256", "-"), Duration.ofSeconds(15));
    }

    private void assertDirectoryContainsOnly(Path... expected) throws IOException {
        try (var files = Files.list(directory)) {
            assertEquals(List.of(expected).stream().sorted().toList(), files.sorted().toList());
        }
    }
}
