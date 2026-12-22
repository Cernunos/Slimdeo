// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recovery.Kind;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.CandidateFingerprint;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdaptiveAv1ConversionTest {
    private static final List<Integer> EXCERPT_GRID = List.of(38, 32, 26, 20, 17, 15);
    private static final int SOURCE_BYTES = 1_000;
    private static final int SOURCE_FRAMES = 1_309;
    private static final EncodingToolStatus TOOLS =
            new EncodingToolStatus(Optional.of("8.1.4"), Optional.of("8.1.4"), true, true);

    @Test
    void explores15Then10Then12AndPublishesOnlyTheSmallestVerifiedCandidate(@TempDir Path root) throws Exception {
        var fixture = new Fixture(root, OptionalInt.empty(), Map.of(
                15, new Trial("94.287831", 570),
                10, new Trial("97.20", 860),
                12, new Trial("95", 700)));

        var result = fixture.convert();

        assertEquals(EXCERPT_GRID, fixture.samples);
        fixture.assertAttempts(15, 10, 12);
        assertTrue(fixture.crf10RetainedAt12);
        assertTrue(result.published());
        assertEquals(Optional.of(BigDecimal.valueOf(95)), result.vmafScore());
        assertEquals(12, result.crf());
        assertEquals(700, result.candidateBytes());
        var trace = result.searchTrace().orElseThrow();
        assertEquals(CrfSearchTrace.Origin.EXCERPTS, trace.origin());
        var integral = trace.attempts().stream().filter(attempt -> attempt.phase() == CrfSearchTrace.Phase.FULL_FILE)
                .toList();
        assertEquals(List.of(15, 10, 12), integral.stream().map(CrfSearchTrace.Attempt::crf).toList());
        assertEquals(CrfSearchTrace.Outcome.MISSED, integral.getFirst().quality());
        assertEquals(CrfSearchTrace.Outcome.MET, integral.getFirst().size());
        assertEquals(OptionalInt.of(10), integral.getFirst().nextCrf());
        assertEquals(CrfSearchTrace.Reason.TARGET_MARGIN, trace.stopReason());
        assertEquals(Optional.of(trace), fixture.preparedTrace);
        fixture.assertPublished(12);
    }

    @Test
    void recordsBothConstraintsForTheRejectedCandidateAtVmaf95(@TempDir Path root) throws Exception {
        var fixture = new Fixture(root, OptionalInt.empty(), Map.of(15, new Trial("94.916653", 1_265)));

        var result = fixture.convert();

        fixture.assertAttempts(15);
        assertFalse(result.published());
        assertEquals(Optional.of("BELOW_QUALITY_TARGET"), result.rejectionCode());
        var trace = result.searchTrace().orElseThrow();
        assertEquals(CrfSearchTrace.Reason.STOP_CONFLICTING_CONSTRAINTS, trace.stopReason());
        assertEquals(CrfSearchTrace.Outcome.MISSED, trace.attempts().getLast().quality());
        assertEquals(CrfSearchTrace.Outcome.MISSED, trace.attempts().getLast().size());
        assertEquals(OptionalInt.empty(), trace.attempts().getLast().nextCrf());
        assertFalse(Files.exists(fixture.destination));
        fixture.assertOriginalAndCleanup();
    }

    @Test
    void closesHistoryBracketAndReportsTheSmallerCandidateClosestToTarget(@TempDir Path root) throws Exception {
        var fixture = new Fixture(root, OptionalInt.of(28), Map.of(
                28, new Trial("92.389321", 486),
                23, new Trial("94.317687", 833),
                21, new Trial("94.738727", 951),
                19, new Trial("95.23972", 1_132),
                20, new Trial("94.949999", 1_032)));

        var result = fixture.convert();

        assertFalse(result.published());
        assertEquals(21, result.crf());
        assertEquals(951, result.candidateBytes());
        assertEquals(Optional.of(new BigDecimal("94.738727")), result.vmafScore());
        assertTrue(fixture.samples.isEmpty());
        fixture.assertAttempts(28, 23, 21, 19, 20);
        var trace = result.searchTrace().orElseThrow();
        assertEquals(CrfSearchTrace.Reason.MEASURED_BRACKET_EXHAUSTED, trace.stopReason());
        assertEquals(20, trace.attempts().getLast().crf());
        assertFalse(Files.exists(fixture.destination));
        fixture.assertOriginalAndCleanup();
    }

    @Test
    void closesTheReportedPixel6945BracketAfterFourIntegralAttempts(@TempDir Path root) throws Exception {
        int sourceBytes = 36_166_175;
        var fixture = new Fixture(root, OptionalInt.of(32), Map.of(
                32, new Trial("93.52105", 25_194_680),
                27, new Trial("95.209579", 38_755_937),
                29, new Trial("94.649402", 33_072_302),
                28, new Trial("94.912982", 35_578_267)), sourceBytes);

        var result = fixture.convert();

        fixture.assertAttempts(32, 27, 29, 28);
        assertTrue(fixture.samples.isEmpty());
        assertFalse(result.published());
        assertEquals(95, result.targetVmaf());
        assertEquals(28, result.crf());
        assertEquals(sourceBytes, result.sourceBytes());
        assertEquals(35_578_267, result.candidateBytes());
        assertEquals(Optional.of(new BigDecimal("94.912982")), result.vmafScore());
        assertEquals(Optional.of("BELOW_QUALITY_TARGET"), result.rejectionCode());
        assertEquals(CrfSearchTrace.Reason.MEASURED_BRACKET_EXHAUSTED, result.searchTrace().orElseThrow().stopReason());
        assertTrue(fixture.prepared.isEmpty());
        assertFalse(Files.exists(fixture.destination));
        fixture.assertOriginalAndCleanup();
    }

    @Test
    void probesSizeOnceAndRetainsTheOriginalWhenBothCriteriaConflict(@TempDir Path root) throws Exception {
        var fixture = new Fixture(root, OptionalInt.of(20), Map.of(
                20, new Trial("95.531332", 1_526),
                25, new Trial("94.207062", 1_046),
                26, new Trial("94.1", 1_020)));

        var result = fixture.convert();

        assertFalse(result.published());
        assertTrue(fixture.samples.isEmpty());
        fixture.assertAttempts(20, 25, 26);
        assertEquals(20, result.crf());
        assertEquals(Optional.of("NO_SIZE_GAIN"), result.rejectionCode());
        var trace = result.searchTrace().orElseThrow();
        assertEquals(CrfSearchTrace.Reason.NEAR_SIZE_BOUNDARY_PROBE, trace.attempts().get(1).reason());
        assertEquals(CrfSearchTrace.Reason.STOP_CONFLICTING_CONSTRAINTS, trace.stopReason());
        assertFalse(Files.exists(fixture.destination));
        fixture.assertOriginalAndCleanup();
    }

    @Test
    void incompleteMeasurementDoesNotBecomeAReportedQualityPass(@TempDir Path root) throws Exception {
        var fixture = new Fixture(root, OptionalInt.empty(), Map.of(15, new Trial("96", 800)));
        fixture.incompleteAtCrf = OptionalInt.of(15);

        var result = fixture.convert();

        assertFalse(result.published());
        assertEquals(Optional.of("PARTIAL_VMAF_MEASUREMENT"), result.rejectionCode());
        var trace = result.searchTrace().orElseThrow();
        assertEquals(CrfSearchTrace.Reason.VERIFICATION_FAILED, trace.stopReason());
        assertEquals(CrfSearchTrace.Outcome.UNKNOWN, trace.attempts().getLast().quality());
        assertEquals(CrfSearchTrace.Outcome.MET, trace.attempts().getLast().size());
        fixture.assertOriginalAndCleanup();
    }

    @Test
    void preservesAnEarlierVerifiedCandidateWhenRefinementFailsAMediaCheck(@TempDir Path root) throws Exception {
        var fixture = new Fixture(root, OptionalInt.empty(), Map.of(
                15, new Trial("94.287831", 570),
                10, new Trial("97.20", 860),
                12, new Trial("95.20", 700, CheckResult.FAILED)));

        var result = fixture.convert();

        fixture.assertAttempts(15, 10, 12);
        assertTrue(fixture.crf10RetainedAt12);
        assertEquals(Optional.of("TIMELINE_CHANGED"), fixture.attempts.getLast().outcomeCode());
        assertEquals(10, result.crf());
        fixture.assertPublished(10);
    }

    @Test
    void keepsTheVerifiedCandidateWhenRefinementRunsOutOfWorkspace(@TempDir Path root) throws Exception {
        var fixture = new Fixture(root, OptionalInt.empty(), Map.of(
                15, new Trial("94.287831", 570),
                10, new Trial("97.20", 860),
                12, new Trial("95.20", 700)));
        fixture.workspaceFullAtCrf = OptionalInt.of(12);

        assertEquals(10, fixture.convert().crf());
        fixture.assertAttempts(15, 10, 12);
        assertEquals(EncodingAttempt.Outcome.FAILED, fixture.attempts.getLast().outcome());
        fixture.assertPublished(10);
    }

    @Test
    void retainsTheSmallestVerifiedCandidateEvenWhenLaterEligibleCandidatesAreLarger(@TempDir Path root)
            throws Exception {
        var fixture = new Fixture(root, OptionalInt.of(10), Map.of(
                10, new Trial("97.20", 650),
                12, new Trial("95.15", 720),
                11, new Trial("96.01", 680),
                13, new Trial("95", 690)));

        var result = fixture.convert();

        fixture.assertAttempts(10, 12, 11, 13);
        assertTrue(fixture.attempts.stream().allMatch(attempt -> attempt.outcome() == EncodingAttempt.Outcome.PASSED));
        assertEquals(650, result.candidateBytes());
        fixture.assertPublished(10);
    }

    @Test
    void usesALocalHintAsTheFirstEncodeAndRecoversFromAMissedTarget(@TempDir Path root) throws Exception {
        var fixture = new Fixture(root, OptionalInt.of(12), Map.of(
                12, new Trial("94.962421", 684),
                10, new Trial("95", 860)));

        var result = fixture.convert();

        assertTrue(fixture.samples.isEmpty());
        fixture.assertAttempts(12, 10);
        assertEquals(Optional.of("BELOW_QUALITY_TARGET"), fixture.attempts.getFirst().outcomeCode());
        assertEquals(10, result.crf());
        fixture.assertPublished(10);
    }

    @Test
    void retriesExcerptsOnceAfterAnExhaustedHintAndReusesThePreviousIntegralMeasurement(@TempDir Path root)
            throws Exception {
        var fixture = new Fixture(root, OptionalInt.of(30), Map.of(
                30, new Trial("89", 300),
                25, new Trial("91", 370),
                20, new Trial("93", 450),
                15, new Trial("94.287831", 570),
                10, new Trial("95", 860)));

        var result = fixture.convert();

        assertEquals(4, fixture.encodingsBeforeFirstExcerpt);
        assertEquals(EXCERPT_GRID, fixture.samples);
        fixture.assertAttempts(30, 25, 20, 15, 10);
        assertTrue(result.published());
        assertEquals(Optional.of(BigDecimal.valueOf(95)), result.vmafScore());
        assertEquals(860, result.candidateBytes());
        fixture.assertPublished(10);
    }

    @Test
    void cancellationWithAnAlreadyVerifiedCandidatePreservesTheOriginal(@TempDir Path root) throws Exception {
        var fixture = new Fixture(root, OptionalInt.of(10), Map.of(10, new Trial("97.20", 860)));
        fixture.cancelAtCrf = OptionalInt.of(10);

        try {
            assertThrows(InterruptedException.class, fixture::convert);
        } finally {
            Thread.interrupted();
        }

        fixture.assertAttempts(10);
        assertTrue(fixture.prepared.isEmpty());
        assertFalse(Files.exists(fixture.destination));
        fixture.assertOriginalAndCleanup();
    }

    @Test
    void aDifferentRecipeCanRetryTheSameCrfAndPublishesOnlyItsVerifiedWinner(@TempDir Path root) throws Exception {
        var fixture = recoveryFixture(root);
        fixture.recoveryTrials = Map.of(23, new Trial("95.81", 1088), 25, new Trial("95.17", 892));

        var result = fixture.convert();
        var trace = result.searchTrace().orElseThrow();

        fixture.assertAttempts(28, 23, 21, 19, 20, 23, 25);
        assertTrue(fixture.samples.isEmpty());
        assertEquals(CrfSearchTrace.Reason.RECOVERY_RECIPE, trace.attempts().get(4).reason());
        assertEquals(Optional.of(Kind.SVT_VISUAL.recipeId()), trace.attempts().get(5).encoderRecipe());
        assertEquals(Optional.of(Kind.SVT_VISUAL.recipeId()), fixture.attempts.getLast().recipeId());
        var receipt = result.publicationReceipt().orElseThrow();
        assertEquals(Optional.of(Kind.SVT_VISUAL.recipeId()), receipt.recipe().encoderRecipeId());
        assertEquals(25, result.crf());
        assertEquals(List.of(25), fixture.prepared);
        assertEquals(Optional.of(trace), fixture.preparedTrace);
        assertArrayEquals(Fixture.bytes(892, 25), Files.readAllBytes(fixture.destination));
        fixture.assertOriginalAndCleanup();
    }

    @Test
    void independentVerificationAlsoRejectsARecoveryCandidate(@TempDir Path root) throws Exception {
        var fixture = recoveryFixture(root);
        fixture.recoveryTrials = Map.of(23, new Trial("96", 800, CheckResult.FAILED));

        var result = fixture.convert();

        fixture.assertAttempts(28, 23, 21, 19, 20, 23);
        assertEquals(Optional.of("TIMELINE_CHANGED"), fixture.attempts.getLast().outcomeCode());
        assertEquals(CrfSearchTrace.Reason.VERIFICATION_FAILED, result.searchTrace().orElseThrow().stopReason());
        assertTrue(result.publicationReceipt().isEmpty());
        assertTrue(fixture.prepared.isEmpty());
        assertFalse(Files.exists(fixture.destination));
        fixture.assertOriginalAndCleanup();
    }

    @Test
    void triesTheMeasuredSizeBoundaryWithTheLearnedAlternateBeforeRestartingExcerpts(@TempDir Path root)
            throws Exception {
        var fixture = new Fixture(root, OptionalInt.of(32), Map.of(32, new Trial("92.28", 599),
                27, new Trial("94.22", 979), 25, new Trial("94.91", 1198)));
        fixture.recoveryHint = OptionalInt.of(28);
        fixture.recoveryTrials = Map.of(28, new Trial("95.08", 974));

        var result = fixture.convert();

        fixture.assertAttempts(32, 27, 25, 28);
        assertTrue(fixture.samples.isEmpty());
        assertEquals(28, result.crf());
        assertTrue(result.publicationReceipt().isPresent());
        fixture.assertOriginalAndCleanup();
    }

    private static Fixture recoveryFixture(Path root) throws IOException {
        return new Fixture(root, OptionalInt.of(28), Map.of(28, new Trial("92.389321", 485),
                23, new Trial("94.317687", 833), 21, new Trial("94.738727", 951),
                19, new Trial("95.23972", 1132), 20, new Trial("94.949999", 1032)));
    }

    private record Trial(String vmaf, int bytes, CheckResult timeline) {
        Trial(String vmaf, int bytes) {
            this(vmaf, bytes, CheckResult.PASSED);
        }
    }

    private static final class Fixture implements Av1Encoder, Av1Verifier, ConvertAv1.Observer {
        private final Path source;
        private final Path destination;
        private final int sourceBytes;
        private final OptionalInt hint;
        private final Map<Integer, Trial> trials;
        private final List<Integer> samples = new ArrayList<>();
        private final List<EncodingAttempt> attempts = new ArrayList<>();
        private final List<Integer> encodings = new ArrayList<>();
        private final List<Integer> prepared = new ArrayList<>();
        private final List<Path> workDirectories = new ArrayList<>();
        private OptionalInt cancelAtCrf = OptionalInt.empty();
        private OptionalInt workspaceFullAtCrf = OptionalInt.empty();
        private OptionalInt incompleteAtCrf = OptionalInt.empty();
        private Optional<CrfSearchTrace> preparedTrace = Optional.empty();
        private int encodingsBeforeFirstExcerpt = -1;
        private boolean crf10RetainedAt12;
        private Map<Integer, Trial> recoveryTrials = Map.of();
        private Trial encodedTrial;
        private OptionalInt recoveryHint = OptionalInt.empty();

        Fixture(Path directory, OptionalInt hint, Map<Integer, Trial> trials) throws IOException {
            this(directory, hint, trials, SOURCE_BYTES);
        }

        Fixture(Path directory, OptionalInt hint, Map<Integer, Trial> trials, int sourceBytes) throws IOException {
            source = Files.write(directory.resolve("source.mp4"), bytes(sourceBytes, 7));
            destination = directory.resolve("output.mkv");
            this.sourceBytes = sourceBytes;
            this.hint = hint;
            this.trials = trials;
        }

        Av1ConversionResult convert() throws IOException, InterruptedException {
            return new ConvertAv1(this, this, new LocalConversionWorkspace(), () -> TOOLS)
                    .convertAfterToolCheck(source, destination, 95, AudioMode.COPY, VideoTreatment.PRESERVE,
                            ignored -> { }, this, TOOLS);
        }

        @Override
        public boolean supportsAdaptiveCrf() {
            return true;
        }

        @Override
        public Recipe recipe(Path source, Path directory) {
            return new Recipe(OptionalInt.of(6), Optional.of("test-av1-v1"), EXCERPT_GRID);
        }

        @Override
        public OptionalInt suggestedCrf(Recipe recipe) {
            return recipe.id().flatMap(Kind::fromRecipe).isPresent() ? recoveryHint : hint;
        }

        @Override
        public BigDecimal sampleScore(Path source, Duration duration, Path directory, int crf) {
            if (samples.isEmpty()) {
                encodingsBeforeFirstExcerpt = encodings.size();
            }
            samples.add(crf);
            return BigDecimal.valueOf(94);
        }

        @Override
        public Optional<Recovery> prepareRecovery(Path source, Path directory, AudioMode audio, VideoTreatment treatment) {
            if (recoveryTrials.isEmpty()) {
                return Optional.empty();
            }
            var kind = Kind.SVT_VISUAL;
            var recipe = new Recipe(OptionalInt.of(6), Optional.of(kind.recipeId()));
            return Optional.of(new Recovery(kind, new PreparedEncoding(recipe,
                    (candidate, crf, frames) -> writeCandidate(candidate, crf, recoveryTrials.get(crf)))));
        }

        @Override
        public void encode(Path source, Path candidate, int crf) throws IOException {
            writeCandidate(candidate, crf, trials.get(crf));
        }

        private void writeCandidate(Path candidate, int crf, Trial attempt) throws IOException {
            assertFalse(Files.exists(destination));
            if (attempt == null) {
                throw new AssertionError("Unexpected CRF " + crf);
            }
            if (crf == 12) {
                crf10RetainedAt12 = Files.exists(candidate.resolveSibling("candidate-10.mkv"));
            }
            encodedTrial = attempt;
            encodings.add(crf);
            workDirectories.add(candidate.getParent());
            Files.write(candidate, bytes(attempt.bytes(), crf));
            if (workspaceFullAtCrf.orElse(-1) == crf) {
                throw ConversionFailure.fullWorkspace(new IOException("Confirmed full staging volume"));
            }
        }

        @Override
        public Duration validateSource(Path source, Path directory) {
            return Duration.ofSeconds(22);
        }

        @Override
        public PublicationEvidence verify(Path source, Path candidate, Path directory) throws IOException {
            var trial = encodedTrial;
            var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
            for (var check : MediaCheck.values()) {
                checks.put(check, CheckResult.PASSED);
            }
            checks.put(MediaCheck.TIMELINE, trial.timeline());
            var frames = OptionalLong.of(SOURCE_FRAMES);
            var measuredFrames = incompleteAtCrf.orElse(-1) == encodings.getLast()
                    ? OptionalLong.of(SOURCE_FRAMES - 1L) : frames;
            var measurement = new VmafMeasurement("vmaf", "vmaf_v0.6.1", new BigDecimal(trial.vmaf()),
                    Coverage.FULL_FILE, measuredFrames);
            var chroma = new ChromaMeasurement(SOURCE_FRAMES, BigDecimal.valueOf(42), BigDecimal.valueOf(43));
            return new PublicationEvidence(Files.size(source), Files.size(candidate), Optional.of(measurement),
                    checks, Optional.empty(), frames, Optional.of(chroma));
        }

        @Override
        public void attempted(EncodingAttempt attempt) {
            if (attempt.scope() == Coverage.FULL_FILE) {
                attempts.add(attempt);
                if (cancelAtCrf.orElse(-1) == attempt.crf()) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        @Override
        public void beforePublication(CandidateFingerprint candidate, Av1ConversionResult result) {
            assertFalse(Files.exists(destination));
            String prefix = result.publicationReceipt().flatMap(receipt -> receipt.recipe().encoderRecipeId())
                    .flatMap(Kind::fromRecipe).isPresent() ? "recovery-candidate-" : "candidate-";
            assertEquals(prefix + result.crf() + ".mkv", candidate.identity().canonicalPath().getFileName().toString());
            prepared.add(result.crf());
            preparedTrace = result.searchTrace();
        }

        void assertAttempts(Integer... expected) {
            assertEquals(List.of(expected), encodings);
            assertEquals(List.of(expected), attempts.stream().map(EncodingAttempt::crf).toList());
        }

        void assertPublished(int crf) throws IOException {
            assertEquals(List.of(crf), prepared);
            assertArrayEquals(bytes(trials.get(crf).bytes(), crf), Files.readAllBytes(destination));
            assertOriginalAndCleanup();
        }

        void assertOriginalAndCleanup() throws IOException {
            assertArrayEquals(bytes(sourceBytes, 7), Files.readAllBytes(source));
            workDirectories.forEach(path -> assertFalse(Files.exists(path), "Workspace remains at " + path));
        }

        private static byte[] bytes(int size, int fill) {
            byte[] data = new byte[size];
            Arrays.fill(data, (byte) fill);
            return data;
        }
    }
}
