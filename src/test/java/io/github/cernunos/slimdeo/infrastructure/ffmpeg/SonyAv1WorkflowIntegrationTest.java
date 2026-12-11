// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import io.github.cernunos.slimdeo.application.AnalyzeAv1Batch;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch;
import io.github.cernunos.slimdeo.application.DurableAv1Batch;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;
import io.github.cernunos.slimdeo.application.VideoTreatment;
import io.github.cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchStore;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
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
        Path cube = directory.resolve("LUT de recette.cube");
        Files.writeString(cube, """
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
        var rendered = VideoTreatment.applyLut(cube, files);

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
        var summary = observed.summaries().getFirst();
        assertEquals(1, observed.summaries().size());
        assertTrue(observed.ignoredAttempts() > 0);
        assertEquals(1, summary.testedSources());
        assertEquals(1, summary.eligibleSources());
        assertEquals("libaom-av1-422-v1", summary.group().recipeId());
        assertEquals(AudioMode.FLAC, summary.group().audioMode());
        assertEquals(original, files.sha256(source));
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

    private Path cameraLikeRecording(String dimensions, int fps, String duration) throws Exception {
        Path source = directory.resolve("Plan test caméra.mov");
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
