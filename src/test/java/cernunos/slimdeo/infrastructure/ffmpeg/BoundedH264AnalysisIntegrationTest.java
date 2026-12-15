// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.ArrayList;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.AnalysisObservations;
import cernunos.slimdeo.application.batch.RunPreparation;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.AnalysisBudgetExceededException;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionWorkspace;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class BoundedH264AnalysisIntegrationTest {
    private static final int TARGET = 95;
    private final LocalBatchFiles files = new LocalBatchFiles();
    @TempDir
    Path directory;

    @Test
    void analyzesTheLongMp4ThenPublishesOnlyAfterFullFileVmafAndStrictSizeGain() throws Exception {
        Path source = media().video("plan long.mp4", BoundedH264TestMedia.FRAME_RATE);
        Path occupied = Files.writeString(directory.resolve("plan long-av1.mkv"), "Previous export");
        String inputHash = files.sha256(source);
        String occupiedHash = files.sha256(occupied);
        var converter = converter();

        var analysis = analyze(source).analysis().orElseThrow();

        assertTrue(analysis.boundedPreflight());
        assertTrue(analysis.reachesSampleTarget());
        assertThrows(FileAlreadyExistsException.class,
                () -> converter.convert(source, occupied, TARGET, ignored -> { }));
        Path output = directory.resolve("export vérifié.mkv");
        var publication = converter.convert(source, output, TARGET, ignored -> { });

        assertTrue(publication.published(), publication::toString);
        assertTrue(Files.size(output) < Files.size(source), publication::toString);
        var proof = VmafScorer.measure(source, output, directory, Coverage.FULL_FILE, Duration.ofMinutes(2));
        assertEquals((long) BoundedH264TestMedia.SECONDS * BoundedH264TestMedia.FRAME_RATE, proof.frameCount());
        assertEquals(proof.measurement().score(), publication.vmafScore().orElseThrow());
        assertTrue(proof.measurement().score().compareTo(BigDecimal.valueOf(TARGET)) >= 0);
        assertEquals(inputHash, files.sha256(source));
        assertEquals(occupiedHash, files.sha256(occupied));
    }

    @Test
    void usesBoundedPreflightForTheQualifiedStereoAacTrack() throws Exception {
        var media = media();
        Path source = media.withAudio(media.video("sans audio.mp4", BoundedH264TestMedia.FRAME_RATE),
                "avec AAC stéréo.mp4", false);
        String inputHash = files.sha256(source);

        var plan = plan(source);
        var snapshots = new ArrayList<AnalysisObservations.Snapshot>();
        var observations = new AnalysisObservations(plan, snapshots::add);
        var recipe = new BatchRecipe(TARGET, AudioMode.AUTO, VideoTreatment.PRESERVE);
        var report = new AnalyzeAv1Batch(converter(), files).analyzeObserved(plan, recipe, observations);
        var analysis = report.estimates().getFirst().analysis().orElseThrow();
        assertEquals(RunPreparation.Phase.ANALYSIS_TOOLS, snapshots.getFirst().preparation().orElseThrow().phase());
        var rows = snapshots.stream().flatMap(snapshot -> snapshot.row().stream()).toList();
        assertTrue(rows.stream().anyMatch(row -> row.step().orElseThrow() == ConversionStage.SAMPLING));
        assertTrue(rows.stream().flatMap(row -> row.attemptDetails().stream())
                .anyMatch(attempt -> attempt.invocation().isPresent()), "Actual encoder launch must be observed");
        assertEquals(ConversionStage.VALIDATING, rows.getLast().step().orElseThrow());
        assertEquals(RunPreparation.Phase.ANALYSIS_SPACE, snapshots.getLast().preparation().orElseThrow().phase());
        assertEquals(1, snapshots.getLast().completed());
        int count = snapshots.size();
        observations.heartbeat();
        assertEquals(count, snapshots.size());

        assertTrue(analysis.boundedPreflight());
        assertTrue(analysis.reachesSampleTarget());
        assertFalse(Files.exists(directory.resolve("avec AAC stéréo-av1.mkv")));
        assertEquals(inputHash, files.sha256(source));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void marksTheBudgetExhaustedForAnExcessiveGopOrAnInconsistentDuration(boolean longGop) throws Exception {
        var media = media();
        Path source = media.video("hors budget.mp4", longGop ? 1800 : BoundedH264TestMedia.FRAME_RATE);
        if (!longGop) {
            media.shortenDeclaredDurationOnly(source);
        }
        String inputHash = files.sha256(source);
        Path output = directory.resolve("hors budget-av1.mkv");

        var estimate = analyze(source);

        assertTrue(estimate.analysis().isEmpty());
        assertInstanceOf(AnalysisBudgetExceededException.class, estimate.error().orElseThrow());
        assertFalse(Files.exists(output));
        if (longGop) {
            var publication = converter().convert(source, output, TARGET, ignored -> { });
            assertTrue(publication.published(), publication::toString);
            assertTrue(publication.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(TARGET)) >= 0);
            assertTrue(Files.size(output) < Files.size(source), publication::toString);
        }
        assertEquals(inputHash, files.sha256(source));
    }

    @Test
    void defersIntegrityOutsideTheExcerptsAndRejectsTheDamagedVideoAtConversion() throws Exception {
        var media = media();
        Path source = media.video("image endommagée.mp4", BoundedH264TestMedia.FRAME_RATE);
        media.damageKeyframeOutsideExcerpts(source);
        String inputHash = files.sha256(source);
        Path output = directory.resolve("refus hors extrait.mkv");

        var analysis = analyze(source).analysis().orElseThrow();

        assertTrue(analysis.boundedPreflight());
        assertTrue(analysis.reachesSampleTarget());
        var failure = assertThrows(UnsupportedSourceException.class,
                () -> converter().convert(source, output, TARGET, ignored -> { }));
        assertEquals(UnsupportedSourceException.Reason.UNSUPPORTED_FRAME_TIMING, failure.reason());
        assertFalse(Files.exists(output));
        assertEquals(inputHash, files.sha256(source));
    }

    @Test
    void keepsTheExistingTrackRefusalOnTheLongMp4() throws Exception {
        var media = media();
        Path source = media.withAudio(media.video("sans piste.mp4", BoundedH264TestMedia.FRAME_RATE),
                "deux pistes.mp4", true);
        String inputHash = files.sha256(source);

        var estimate = analyze(source);

        assertTrue(estimate.analysis().isEmpty());
        var failure = assertInstanceOf(UnsupportedSourceException.class, estimate.error().orElseThrow());
        assertEquals(UnsupportedSourceException.Reason.MULTIPLE_AUDIO_TRACKS, failure.reason());
        assertEquals(inputHash, files.sha256(source));
        assertFalse(Files.exists(directory.resolve("deux pistes-av1.mkv")));
    }

    @Test
    void refusesAReplacementJustBeforeReturningTheAnalysis() throws Exception {
        var media = media();
        Path source = media.video("original.mp4", BoundedH264TestMedia.FRAME_RATE);
        Path previous = directory.resolve("avant remplacement.mp4");
        Path replacement = Files.copy(source, directory.resolve("nouvelle source.mp4"));
        media.changeMinorBrandVersion(replacement);
        Files.setLastModifiedTime(replacement, Files.getLastModifiedTime(source));
        String inputHash = files.sha256(source);
        String replacementHash = files.sha256(replacement);
        var workspace = new ReplacingAnalysisWorkspace(new LocalConversionWorkspace(), previous, replacement);
        var tools = new FfmpegToolsProbe();
        var analyzer = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(), workspace, tools);

        var failure = assertThrows(ConversionPreflightException.class,
                () -> analyzer.analyze(source, Files.size(source), TARGET, AudioMode.AUTO, tools.inspect()));

        assertEquals(ConversionPreflightException.Reason.SOURCE_CHANGED, failure.reason());
        assertEquals(inputHash, files.sha256(previous));
        assertEquals(replacementHash, files.sha256(source));
        assertFalse(Files.exists(directory.resolve("original-av1.mkv")));
    }

    private BoundedH264TestMedia media() {
        return new BoundedH264TestMedia(directory);
    }

    private BatchPlan plan(Path source) throws IOException, InterruptedException {
        return new PlanAv1Batch(files).plan(new BatchRequest(List.of(source), List.of(), Optional.empty(), false, "-av1"));
    }

    private AnalyzeAv1Batch.Estimate analyze(Path source) throws IOException, InterruptedException {
        return new AnalyzeAv1Batch(converter(), files)
                .analyze(plan(source), TARGET, AudioMode.AUTO, ignored -> { }).getFirst();
    }

    static ConvertAv1 converter() {
        return new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(), new LocalConversionWorkspace(),
                new FfmpegToolsProbe());
    }

    private record ReplacingAnalysisWorkspace(ConversionWorkspace delegate, Path original, Path replacement)
            implements ConversionWorkspace {
        @Override
        public Staging open(Path source, Path destination) throws IOException, InterruptedException {
            return delegate.open(source, destination);
        }

        @Override
        public SourceStaging openAnalysis(Path source) throws IOException, InterruptedException {
            return new ReplaceAtFinalCheck(delegate.openAnalysis(source), source, original, replacement);
        }
    }

    private record ReplaceAtFinalCheck(ConversionWorkspace.SourceStaging delegate, Path source, Path original,
                                       Path replacement) implements ConversionWorkspace.SourceStaging {
        @Override
        public Path directory() {
            return delegate.directory();
        }

        @Override
        public void checkSource() throws IOException, InterruptedException {
            Files.move(source, original);
            Files.move(replacement, source);
            delegate.checkSource();
        }

        @Override
        public void checkSourceIdentity() throws IOException, InterruptedException {
            delegate.checkSourceIdentity();
        }

        @Override
        public OptionalLong temporaryBytes() {
            return delegate.temporaryBytes();
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }
}
