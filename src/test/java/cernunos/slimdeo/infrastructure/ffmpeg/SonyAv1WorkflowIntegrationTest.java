// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.BatchRunControl;
import cernunos.slimdeo.application.batch.ConvertAv1Batch;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.DurableAv1Batch;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.batch.RowOptionsEdit;
import cernunos.slimdeo.application.batch.RowOptionsEdit.FieldEdit;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.SelectLut;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.files.LocalBatchStore;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class SonyAv1WorkflowIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofMinutes(2);
    private static final String TIMECODE = "01:02:03:04";

    @TempDir
    Path directory;

    @Test
    void analyzesAndPublishesBothRenderingsWithTimecodeAndPreservesTheInputs() throws Exception {
        var files = new LocalBatchFiles();
        var encoder = new FfmpegAv1Encoder();
        var converter = new ConvertAv1(encoder, new FfmpegAv1Verifier(),
                new LocalConversionWorkspace(), new FfmpegToolsProbe());
        var planner = new PlanAv1Batch(files);
        var analyzer = new AnalyzeAv1Batch(converter, files);
        var batch = new DurableAv1Batch(new ConvertAv1Batch(converter, files), files, new Ffprobe(),
                new LocalBatchStore(directory.resolve("state")));
        Path source = cameraLikeRecording("352x288", 25, "2");
        var recipe = encoder.recipe(source, directory);
        assertEquals(Optional.of("libaom-av1-422-v1"), recipe.id());
        assertEquals(6, recipe.preset().orElseThrow());
        String original = files.sha256(source);
        var rendered = recipeLut(files);
        int retainedLogCrf = -1;

        for (var treatment : List.of(VideoTreatment.PRESERVE, rendered)) {
            String suffix = treatment.lut().isPresent() ? "-rec709" : "-log";
            var plan = planner.plan(new BatchRequest(List.of(source), List.of(), Optional.empty(), false, suffix));
            var output = plan.entries().getFirst().destination().orElseThrow();
            var estimate = analyzer.analyze(plan, 95, AudioMode.FLAC, treatment, index -> { }).getFirst();
            assertTrue(estimate.analysis().isPresent(), () -> estimate.error().toString());
            assertFalse(Files.exists(output));
            batch.start(plan, 95, AudioMode.FLAC, treatment, update -> { });
            var snapshot = batch.restore().orElseThrow();
            assertEquals(treatment, snapshot.videoTreatment());
            var update = snapshot.updates().getFirst();
            assertEquals(ConvertAv1Batch.State.PUBLISHED, update.state(), () -> update.error().toString());
            var result = update.result().orElseThrow();
            assertTrue(result.candidateBytes() < result.sourceBytes());
            assertTrue(result.vmafScore().orElseThrow().doubleValue() >= 95);
            assertEquals(Optional.of("flac"), result.outputAudioCodec());
            String metadata = MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-show_entries",
                    "stream=codec_name,pix_fmt,profile,color_space:stream_tags:format_tags",
                    "-of", "default=noprint_wrappers=1", output.toString()), TIMEOUT).toLowerCase(Locale.ROOT);
            assertTrue(metadata.contains("profile=professional") && metadata.contains("pix_fmt=yuv422p10le"), metadata);
            assertTrue(metadata.contains("tag:timecode=" + TIMECODE), metadata);
            assertTrue(metadata.contains(CameraArchiveParts.ZIP_NAME), metadata);
            assertTrue(metadata.contains("tag:title=plan s-log3 de recette"), metadata);
            if (treatment.lut().isPresent()) {
                assertTrue(metadata.contains("tag:slimdeo_lut_sha256=" + rendered.lut().orElseThrow().sha256()), metadata);
                assertTrue(metadata.contains("color_space=bt709"), metadata);
                assertFalse(metadata.contains("tag:capture_colorspace="), metadata);
                assertFalse(metadata.contains("tag:capture_signal="), metadata);
            } else {
                retainedLogCrf = result.crf();
                assertTrue(metadata.contains("tag:capture_gamma=s-log3"), metadata);
                assertTrue(metadata.contains("tag:capture_colorspace=s-gamut3.cine/s-log3"), metadata);
                assertTrue(metadata.contains("tag:capture_signal=s-gamut3/s-log3"), metadata);
            }
            String outputHash = files.sha256(output);
            assertThrows(FileAlreadyExistsException.class,
                    () -> converter.convert(source, output, 95, AudioMode.FLAC, treatment, step -> { }));
            assertEquals(outputHash, files.sha256(output));
            assertEquals(original, files.sha256(source));
        }

        var observed = batch.observedSettings().forTarget(95);
        int chosen = retainedLogCrf;
        var summary = observed.summaries().stream().filter(entry -> entry.group().crf() == chosen)
                .findFirst().orElseThrow();
        assertTrue(observed.summaries().size() <= 4);
        assertTrue(observed.summaries().stream().allMatch(entry -> entry.testedSources() == 1));
        assertTrue(observed.ignoredAttempts() > 0);
        assertEquals(1, summary.testedSources());
        assertEquals(1, summary.eligibleSources());
        assertEquals("libaom-av1-422-v1", summary.group().recipeId());
        assertEquals(AudioMode.FLAC, summary.group().audioMode());
        assertEquals(original, files.sha256(source));
    }

    @Test
    void analyzesAndResumesAnEditedBatchWithDifferentRecipes() throws Exception {
        var files = new LocalBatchFiles();
        var verifier = new FfmpegAv1Verifier();
        var converter = new ConvertAv1(new FfmpegAv1Encoder(), verifier,
                new LocalConversionWorkspace(), new FfmpegToolsProbe());
        var rendered = recipeLut(files);
        Path first = cameraLikeRecording("A caméra.mov", "352x288", 25, "2");
        Path second = cameraLikeRecording("B caméra.mov", "352x288", 25, "1.28");
        Path third = cameraLikeRecording("C caméra.mov", "352x288", 25, "0.96");
        Path outputA = Files.createDirectory(directory.resolve("Premier dossier"));
        Path outputB = Files.createDirectory(directory.resolve("Second dossier"));
        Path occupied = Files.writeString(directory.resolve("C caméra-av1.mkv"), "previous export");
        var originals = Map.of(first, files.sha256(first), second, files.sha256(second), third, files.sha256(third),
                occupied, files.sha256(occupied), rendered.lut().orElseThrow().path(), rendered.lut().orElseThrow().sha256());
        var recipeA = new BatchRecipe(99, AudioMode.FLAC, rendered);
        var recipeB = new BatchRecipe(95, AudioMode.PCM, VideoTreatment.PRESERVE);
        var defaults = new BatchRecipe(97, AudioMode.COPY, VideoTreatment.PRESERVE);
        var options = new HashMap<>(Map.of(first, new BatchRequest.RowOptions(recipeA, Optional.of(outputA), Optional.empty()),
                second, new BatchRequest.RowOptions(recipeB, Optional.of(outputB), Optional.empty())));
        var edit = new RowOptionsEdit(FieldEdit.keep(), FieldEdit.keep(), FieldEdit.keep(), FieldEdit.keep(),
                FieldEdit.set("-léger"));
        assertTrue(edit.applyTo(options, List.of(first, second)));

        var planner = new PlanAv1Batch(files);
        var sources = List.of(first, second, third);
        var preview = mixedPlan(planner, sources, defaults, options);
        var firstOutput = outputA.resolve("A caméra-léger.mkv");
        var secondOutput = outputB.resolve("B caméra-léger.mkv");
        assertEquals(List.of(firstOutput, secondOutput, occupied.toRealPath()),
                preview.entries().stream().map(entry -> entry.destination().orElseThrow()).toList());
        assertEquals(BatchPlan.Problem.DESTINATION_EXISTS, preview.entries().getLast().problem().orElseThrow());
        assertEquals(List.of(recipeA, recipeB, defaults),
                preview.entries().stream().map(entry -> entry.recipeOr(defaults)).toList());

        var inheritAudio = new RowOptionsEdit(FieldEdit.keep(), FieldEdit.inherit(), FieldEdit.keep(), FieldEdit.keep(),
                FieldEdit.keep());
        assertTrue(inheritAudio.applyTo(options, List.of(first)));
        var inherited = mixedPlan(planner, sources, defaults, options).entries().getFirst().recipeOr(defaults);
        assertEquals(new BatchRecipe(99, AudioMode.COPY, rendered), inherited);
        var approvedDefaults = new BatchRecipe(97, AudioMode.FLAC, VideoTreatment.PRESERVE);
        var plan = mixedPlan(planner, sources, approvedDefaults, options);
        assertEquals(List.of(recipeA, recipeB, approvedDefaults),
                plan.entries().stream().map(entry -> entry.recipeOr(approvedDefaults)).toList());
        var estimates = new AnalyzeAv1Batch(converter, files).analyze(plan, approvedDefaults.targetVmaf(),
                approvedDefaults.audioMode(), approvedDefaults.videoTreatment(), index -> { });
        assertEquals(List.of(99, 95, 97), estimates.stream().map(AnalyzeAv1Batch.Estimate::targetVmaf).toList());
        assertTrue(estimates.stream().allMatch(estimate -> estimate.analysis().isPresent()), estimates::toString);
        assertFalse(Files.exists(firstOutput));
        assertFalse(Files.exists(secondOutput));

        Path state = directory.resolve("state");
        var control = new BatchRunControl(order -> { });
        var terminalUpdates = new ArrayList<ConvertAv1Batch.Update>();
        new DurableAv1Batch(new ConvertAv1Batch(converter, files), files, new Ffprobe(), new LocalBatchStore(state))
                .start(plan, approvedDefaults.targetVmaf(), approvedDefaults.audioMode(), approvedDefaults.videoTreatment(),
                        update -> {
                            if (update.step().orElse(null) == ConversionStage.VERIFYING) {
                                control.finishAfterCurrent();
                            }
                            if (update.state() != State.RUNNING) {
                                terminalUpdates.add(update);
                            }
                        }, control);
        assertTrue(Files.isRegularFile(firstOutput), terminalUpdates::toString);
        String firstOutputHash = files.sha256(firstOutput);
        var reopenedConverter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(),
                new LocalConversionWorkspace(), new FfmpegToolsProbe());
        var reopened = new DurableAv1Batch(new ConvertAv1Batch(reopenedConverter, files), files, new Ffprobe(),
                new LocalBatchStore(state));
        var paused = reopened.restore().orElseThrow();
        assertEquals(List.of(State.PUBLISHED, State.NOT_RUN),
                paused.updates().stream().map(ConvertAv1Batch.Update::state).toList());
        assertEquals(plan.entries(), paused.plan().entries());
        assertTrue(paused.resumable());
        assertFalse(Files.exists(secondOutput));
        var resumed = new ArrayList<Integer>();
        reopened.resume(paused.id(), update -> {
            if (update.state() == State.PUBLISHED) {
                resumed.add(update.index());
            }
        });
        assertEquals(List.of(1), resumed);
        var completed = reopened.restore().orElseThrow();
        assertEquals(List.of(State.PUBLISHED, State.PUBLISHED),
                completed.updates().stream().map(ConvertAv1Batch.Update::state).toList());
        assertEquals(paused.rowIds(), completed.rowIds());
        assertFalse(completed.resumable());
        assertEquals(firstOutputHash, files.sha256(firstOutput));
        assertVerifiedOutput(verifier, first, completed.updates().getFirst(), recipeA, "flac", 50);
        assertVerifiedOutput(verifier, second, completed.updates().get(1), recipeB, "pcm_s24le", 32);
        for (var entry : originals.entrySet()) {
            assertEquals(entry.getValue(), files.sha256(entry.getKey()), entry.getKey().getFileName().toString());
        }
    }

    private static BatchPlan mixedPlan(PlanAv1Batch planner, List<Path> sources, BatchRecipe defaults,
                                       Map<Path, BatchRequest.RowOptions> options) throws Exception {
        return planner.plan(new BatchRequest(sources, List.of(), Optional.empty(), false, "-av1", Set.of(),
                Optional.empty(), defaults, Set.of(), options));
    }

    @Test
    void publishesUhdAtFiftyFramesPerSecondWithTheQualifiedProfile() throws Exception {
        Path source = cameraLikeRecording("3840x2160", 50, "0.16");
        Path destination = directory.resolve("Plan test caméra-av1.mkv");
        var files = new LocalBatchFiles();
        String original = files.sha256(source);
        var encoder = new FfmpegAv1Encoder();
        var converter = new ConvertAv1(encoder, new FfmpegAv1Verifier(),
                new LocalConversionWorkspace(), new FfmpegToolsProbe());

        var recipe = encoder.recipe(source, directory);
        assertEquals(Optional.of("libaom-av1-422-uhd-v1"), recipe.id());
        assertEquals(8, recipe.preset().orElseThrow());
        var result = converter.convert(source, destination, 95, AudioMode.FLAC, step -> { });

        assertTrue(result.candidateBytes() < result.sourceBytes());
        assertTrue(result.vmafScore().orElseThrow().doubleValue() >= 95);
        assertEquals(original, files.sha256(source));
        String metadata = MediaCommands.run(directory, List.of("ffprobe", "-v", "error",
                "-select_streams", "v:0", "-count_frames", "-show_entries",
                "stream=profile,pix_fmt,width,height,r_frame_rate,nb_read_frames:stream_tags=timecode",
                "-of", "default=noprint_wrappers=1", destination.toString()), TIMEOUT).toLowerCase(Locale.ROOT);
        for (String expected : List.of("profile=professional", "pix_fmt=yuv422p10le", "width=3840", "height=2160",
                "r_frame_rate=50/1", "nb_read_frames=8", "tag:timecode=" + TIMECODE)) {
            assertTrue(metadata.contains(expected), metadata);
        }
    }

    private void assertVerifiedOutput(FfmpegAv1Verifier verifier, Path source, ConvertAv1Batch.Update update,
                                      BatchRecipe recipe, String audioCodec, long frames) throws Exception {
        var result = update.result().orElseThrow();
        assertEquals(recipe.targetVmaf(), result.targetVmaf());
        assertTrue(result.candidateBytes() < result.sourceBytes());
        assertEquals(Files.size(result.destination()), result.candidateBytes());
        assertEquals(Optional.of(audioCodec), result.outputAudioCodec());
        Path review = Files.createTempDirectory(directory, "verification-");
        var proof = verifier.prepareSource(source, review, recipe.audioMode(), true, recipe.videoTreatment())
                .verify(result.destination());
        var measurement = proof.measurement().orElseThrow();
        assertEquals(Coverage.FULL_FILE, measurement.coverage());
        assertEquals(frames, measurement.frameCount().orElseThrow());
        assertTrue(measurement.score().compareTo(BigDecimal.valueOf(recipe.targetVmaf())) >= 0);
        assertEquals(0, result.vmafScore().orElseThrow().compareTo(measurement.score()));
        assertEquals(Optional.of(audioCodec), proof.outputAudioCodec());
    }

    private VideoTreatment recipeLut(LocalBatchFiles files) throws Exception {
        Path cube = Files.writeString(directory.resolve("LUT de recette.cube"), """
                LUT_3D_SIZE 2
                1 0 0
                0 0 0
                1 1 0
                0 1 0
                1 0 1
                0 0 1
                1 1 1
                0 1 1
                """);
        return SelectLut.fromFile(cube, files);
    }

    private Path cameraLikeRecording(String dimensions, int fps, String duration) throws Exception {
        return cameraLikeRecording("Plan test caméra.mov", dimensions, fps, duration);
    }

    private Path cameraLikeRecording(String filename, String dimensions, int fps, String duration) throws Exception {
        Path source = directory.resolve(filename);
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-f", "lavfi", "-i", "testsrc2=size=" + dimensions + ":rate=" + fps + ",format=yuv422p10le",
                "-f", "lavfi", "-i", "sine=frequency=450:sample_rate=48000", "-t", duration,
                "-c:v", "libx264", "-qp", "0", "-threads:v", "2", "-pix_fmt", "yuv422p10le",
                "-x264-params", "colorprim=bt709:transfer=bt709:colormatrix=bt709:range=tv:chromaloc=0",
                "-color_range", "tv", "-c:a", "pcm_s16le", "-movflags", "use_metadata_tags",
                "-metadata", "capture_gamma=S-Log3", "-metadata", "capture_colorspace=S-Gamut3.Cine/S-Log3",
                "-metadata", "capture_signal=S-Gamut3/S-Log3", "-metadata", "title=Plan S-Log3 de recette",
                "-timecode", TIMECODE, source.toString()), TIMEOUT);
        return source;
    }
}
