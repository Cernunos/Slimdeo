// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.CandidateFingerprint;
import cernunos.slimdeo.application.conversion.ConvertAv1.Progress;
import cernunos.slimdeo.application.conversion.EncodingAttempt.Outcome;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.domain.batch.FileIdentity;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConvertAv1Test {
    private static final Path SOURCE = Path.of("source.mkv").toAbsolutePath();
    private static final Path DESTINATION = Path.of("source-av1.mkv").toAbsolutePath();

    @ParameterizedTest
    @CsvSource({
            "false, true, true, true, FFMPEG_MISSING",
            "true, false, true, true, FFPROBE_MISSING",
            "true, true, false, true, SVT_AV1_MISSING",
            "true, true, true, false, VMAF_MISSING"
    })
    void stopsBeforeOpeningTheWorkspaceWhenAToolRequirementIsMissing(
            boolean ffmpeg, boolean ffprobe, boolean svtAv1, boolean vmaf, Reason reason) {
        var fixture = new Fixture();
        fixture.toolStatus = new EncodingToolStatus(
                ffmpeg ? Optional.of("8.1.4") : Optional.empty(),
                ffprobe ? Optional.of("8.1.4") : Optional.empty(), svtAv1, vmaf);
        var steps = new ArrayList<ConversionStage>();

        var failure = assertThrows(ConversionPreflightException.class,
                () -> fixture.converter().convert(SOURCE, DESTINATION, steps::add));

        assertEquals(reason, failure.reason());
        assertEquals(List.of(ConversionStage.VALIDATING), steps);
        assertFalse(fixture.opened);
        assertTrue(fixture.sampledCrfs.isEmpty());
        assertTrue(fixture.encodedCrfs.isEmpty());
    }

    @Test
    void reportsADiagnosticFailureWithItsCause() {
        var fixture = new Fixture();
        fixture.toolCheckFailure = new IOException("Cannot run ffprobe");

        var failure = assertThrows(ConversionPreflightException.class,
                () -> fixture.converter().convert(SOURCE, DESTINATION, step -> { }));

        assertEquals(Reason.TOOL_CHECK_FAILED, failure.reason());
        assertSame(fixture.toolCheckFailure, failure.getCause());
        assertFalse(fixture.opened);
    }

    @Test
    void refusesAnInvalidDestinationBeforeInspectingTools() {
        var fixture = new Fixture();

        var failure = assertThrows(ConversionPreflightException.class,
                () -> fixture.converter().convert(SOURCE, Path.of("output.mp4"), step -> { }));

        assertEquals(Reason.INVALID_DESTINATION, failure.reason());
        assertEquals(0, fixture.toolChecks);
        assertFalse(fixture.opened);
    }

    @Test
    void selectsTheFirstQualifyingSettingAndPublishesAtExactly95() throws Exception {
        var fixture = new Fixture();
        fixture.sampleScores.put(38, new BigDecimal("94.99"));
        fixture.evidence.add(evidence("95", 800, Coverage.FULL_FILE));

        var result = fixture.converter().convert(SOURCE, DESTINATION, step -> { });

        assertTrue(result.published());
        assertTrue(result.chroma().orElseThrow().meetsMinimum());
        assertEquals(DESTINATION, result.destination());
        assertEquals(95, result.targetVmaf());
        assertEquals(32, result.crf());
        assertEquals(Optional.of(new BigDecimal("95")), result.vmafScore());
        assertEquals(1_000, result.sourceBytes());
        assertEquals(800, result.candidateBytes());
        assertEquals(List.of(38, 32), fixture.sampledCrfs);
        assertEquals(List.of(32), fixture.encodedCrfs);
        assertEquals(fixture.candidates.getFirst(), fixture.publishedCandidate);
        assertTrue(fixture.sourceCheckedBeforePublication);
        assertTrue(fixture.closed);
    }

    @Test
    void preparesReferencesOnceForAnalysisEvenWithoutAContentFingerprint() throws Exception {
        var fixture = new Fixture();
        fixture.sampleScores.put(38, new BigDecimal("94.99"));

        var analysis = fixture.converter().analyze(SOURCE, 1_000, 95, AudioMode.COPY, fixture.toolStatus);

        assertTrue(analysis.reachesSampleTarget());
        assertEquals(32, analysis.crf());
        assertEquals(List.of(38, 32), fixture.sampledCrfs);
        assertEquals(1, fixture.samplePreparations);
        assertEquals(1, fixture.sourceChecks);
        assertFalse(fixture.opened);
        assertTrue(fixture.closed);
    }

    @Test
    void usesBoundedReferencesOnlyWhenTheSourceAnalysisDefersFullVerification() throws Exception {
        var fixture = new Fixture();
        fixture.boundedAnalysis = true;

        var analysis = fixture.converter().analyze(SOURCE, 1_000, 95, AudioMode.COPY, fixture.toolStatus);

        assertTrue(analysis.boundedPreflight());
        assertTrue(analysis.reachesSampleTarget());
        assertEquals(1, fixture.boundedPreparations);
        assertEquals(0, fixture.samplePreparations);
        assertEquals(1, fixture.sourceChecks);
        assertTrue(fixture.closed);
        assertFalse(fixture.opened);
    }

    @Test
    void includesObservedCostsAndChecksTheSourceWhenTheAnalysisBudgetRunsOut() {
        var fixture = new Fixture();
        fixture.boundedAnalysis = true;
        fixture.analysisLimit = new AnalysisBudgetExceededException("The excerpt budget was reached.");

        var partial = assertThrows(AnalysisBudgetExceededException.class,
                () -> fixture.converter().analyze(SOURCE, 1_000, 95, AudioMode.COPY, fixture.toolStatus));

        assertSame(fixture.analysisLimit, partial.getCause());
        assertEquals(List.of(ConversionStage.VALIDATING, ConversionStage.SAMPLING),
                partial.costs().stream().map(StageCost::step).toList());
        assertEquals(1, fixture.sourceChecks);
        assertTrue(fixture.sampledCrfs.isEmpty());
        assertTrue(fixture.closed);
    }

    @Test
    void appliesTheRecipeFallbackToAnalysisAndIntegralVerification() throws Exception {
        var fixture = new Fixture();
        fixture.recipe = fixture.recipe.withAdditionalCrf(12);
        fixture.defaultSampleScore = new BigDecimal("94.88");
        fixture.sampleScores.put(12, new BigDecimal("95.23"));
        var analyzer = fixture.converter();

        var analysis = analyzer.analyze(SOURCE, 1_000, 95, AudioMode.COPY, fixture.toolStatus);

        assertTrue(analysis.reachesSampleTarget());
        assertEquals(12, analysis.crf());
        assertEquals(List.of(38, 32, 26, 20, 14, 12), fixture.sampledCrfs);
        fixture.sampleScores.put(14, new BigDecimal("95.01"));
        fixture.evidence.add(evidence("94.88", 800, Coverage.FULL_FILE));
        fixture.evidence.add(evidence("95.23", 900, Coverage.FULL_FILE));

        var result = fixture.converter().convert(SOURCE, DESTINATION, step -> { });

        assertTrue(result.published());
        assertEquals(12, result.crf());
        assertEquals(List.of(14, 12), fixture.encodedCrfs);
        assertEquals(List.of(fixture.candidates.getFirst()), fixture.discardedCandidates);
    }

    @Test
    void retriesExcessiveChromaDifferencesWithoutPublishingEitherRefusedCandidate() throws Exception {
        var fixture = new Fixture();
        fixture.sampleScores.put(38, BigDecimal.valueOf(90));
        fixture.sampleScores.put(32, BigDecimal.valueOf(90));
        fixture.sampleScores.put(26, BigDecimal.valueOf(90));
        var otherwiseEligible = evidence("99", 800, Coverage.FULL_FILE);
        var chroma = Optional.of(new ChromaMeasurement(50, BigDecimal.valueOf(12), BigDecimal.valueOf(14)));
        var refused = new PublicationEvidence(1_000, 800, otherwiseEligible.measurement(), otherwiseEligible.mediaChecks(),
                Optional.empty(), OptionalLong.of(50), chroma);
        fixture.evidence.add(refused);
        fixture.evidence.add(refused);
        var reported = new ArrayList<EncodingAttempt>();
        var observer = new ConvertAv1.Observer() {
            @Override
            public void attempted(EncodingAttempt attempt) {
                if (attempt.scope() == Coverage.FULL_FILE) {
                    reported.add(attempt);
                }
            }

            @Override
            public void beforePublication(CandidateFingerprint candidate, Av1ConversionResult verifiedResult) {
                throw new AssertionError("A chroma-rejected candidate cannot reach publication");
            }
        };

        var result = fixture.converter().convertAfterToolCheck(SOURCE, DESTINATION, 95, step -> { }, observer);

        assertEquals(Optional.of("CHROMA_BELOW_THRESHOLD"), result.rejectionCode());
        assertFalse(result.chroma().orElseThrow().meetsMinimum());
        assertEquals(2, reported.size());
        assertTrue(reported.stream().allMatch(attempt -> attempt.outcome() == Outcome.REJECTED));
        assertEquals(List.of(fixture.candidates.getFirst()), fixture.discardedCandidates);
        assertNull(fixture.publishedCandidate);
        assertTrue(fixture.closed);
    }

    @ParameterizedTest
    @CsvSource({"95,94.99", "97,96.99", "99,98.99"})
    void appliesTheChosenTargetToSamplingAndToWholeVideoRetries(int target, String belowTarget) throws Exception {
        var fixture = new Fixture();
        fixture.sampleScores.put(38, new BigDecimal(belowTarget));
        fixture.defaultSampleScore = BigDecimal.valueOf(target);
        fixture.evidence.add(evidence(belowTarget, 720, Coverage.FULL_FILE));
        fixture.evidence.add(evidence(Integer.toString(target), 810, Coverage.FULL_FILE));
        var updates = new ArrayList<Progress>();

        var result = fixture.converter().convertAfterToolCheck(SOURCE, DESTINATION, target, AudioMode.COPY,
                updates::add, new ConvertAv1.Observer() { }, fixture.toolStatus);

        assertTrue(result.published());
        assertEquals(target, result.targetVmaf());
        assertEquals(26, result.crf());
        assertEquals(List.of(38, 32), fixture.sampledCrfs);
        assertEquals(List.of(32, 26), fixture.encodedCrfs);
        assertEquals(List.of(fixture.candidates.getFirst()), fixture.discardedCandidates);
        assertEquals(fixture.candidates.getLast(), fixture.publishedCandidate);
        assertTrue(fixture.closed);
        var sampling = updates.stream().filter(update -> update.step() == ConversionStage.SAMPLING && update.attempt().isPresent()).toList();
        assertEquals(List.of(1, 2), sampling.stream().map(update -> update.attempt().orElseThrow()).toList());
        assertTrue(sampling.stream().allMatch(update -> update.attemptDetails().orElseThrow().maximumAttempts() >= 2));
        var fullPasses = updates.stream()
                .filter(update -> update.attemptDetails().isPresent() && update.step() != ConversionStage.SAMPLING)
                .distinct().toList();
        assertEquals(List.of(ConversionStage.ENCODING, ConversionStage.VERIFYING, ConversionStage.ENCODING, ConversionStage.VERIFYING),
                fullPasses.stream().map(Progress::step).toList());
        assertEquals(List.of(1, 1, 2, 2), fullPasses.stream().map(update -> update.attempt().orElseThrow()).toList());
        assertTrue(fullPasses.stream().allMatch(update -> update.fraction().isEmpty()));
        var candidateReads = updates.stream().filter(update ->
                update.fingerprint().map(read -> read.bytesRead() == read.expectedBytes()).orElse(false)).toList();
        assertEquals(List.of(ConversionStage.VERIFYING, ConversionStage.VERIFYING, ConversionStage.VERIFYING,
                ConversionStage.PUBLISHING, ConversionStage.PUBLISHING), candidateReads.stream().map(Progress::step).toList());
        assertEquals(List.of(1, 1, 2, 2, 2), candidateReads.stream().map(update -> update.attempt().orElseThrow()).toList());
        assertEquals(List.of(720L, 720L, 810L, 810L, 810L), candidateReads.stream()
                .map(update -> update.fingerprint().orElseThrow().bytesRead()).toList());
        assertTrue(candidateReads.stream().allMatch(update ->
                update.fingerprint().orElseThrow().purpose() == ReadProgress.Purpose.CANDIDATE));
    }

    @ParameterizedTest
    @CsvSource({"95,94.999", "97,96.999", "99,98.999"})
    void doesNotLowerTheTargetWhenNoSettingQualifies(int target, String belowTarget) throws Exception {
        var fixture = new Fixture();
        fixture.defaultSampleScore = new BigDecimal(belowTarget);
        fixture.evidence.add(evidence(belowTarget, 800, Coverage.FULL_FILE));

        var result = fixture.converter().convert(SOURCE, DESTINATION, target, step -> { });

        assertFalse(result.published());
        assertEquals(target, result.targetVmaf());
        assertEquals(Optional.of("BELOW_QUALITY_TARGET"), result.rejectionCode());
        assertNull(fixture.publishedCandidate);
        assertTrue(fixture.closed);
    }

    @Test
    void exposesOnlyTheThreeSupportedTargets() {
        var fixture = new Fixture();
        var converter = fixture.converter();

        assertEquals(List.of(95, 97, 99), converter.supportedTargets());
        assertThrows(IllegalArgumentException.class, () -> converter.convert(SOURCE, DESTINATION, 96, step -> { }));
        assertFalse(fixture.opened);
    }

    @Test
    void testsTheStrongestSettingOnTheWholeVideoWhenNoExcerptQualifies() throws Exception {
        var fixture = new Fixture();
        fixture.defaultSampleScore = new BigDecimal("94.50");
        fixture.evidence.add(evidence("95.10", 810, Coverage.FULL_FILE));

        var result = fixture.converter().convert(SOURCE, DESTINATION, step -> { });

        assertTrue(result.published());
        assertEquals(14, result.crf());
        assertEquals(List.of(14), fixture.encodedCrfs);
        assertEquals(fixture.candidates.getFirst(), fixture.publishedCandidate);
        assertTrue(fixture.closed);
    }

    @Test
    void rejectsEvenAPerfectScoreIfItWasMeasuredOnExcerpts() throws Exception {
        var fixture = new Fixture();
        fixture.evidence.add(evidence("100", 800, Coverage.EXCERPTS));

        var result = fixture.converter().convert(SOURCE, DESTINATION, step -> { });

        assertFalse(result.published());
        assertEquals(Optional.of("PARTIAL_VMAF_MEASUREMENT"), result.rejectionCode());
        assertNull(fixture.publishedCandidate);
        assertTrue(fixture.closed);
    }

    @ParameterizedTest
    @ValueSource(ints = {95, 97, 99})
    void rejectsACandidateOfTheSameSizeEvenWithSufficientQuality(int target) throws Exception {
        var fixture = new Fixture();
        fixture.defaultSampleScore = BigDecimal.valueOf(target);
        fixture.evidence.add(evidence(Integer.toString(target), 1_000, Coverage.FULL_FILE));

        var result = fixture.converter().convert(SOURCE, DESTINATION, target, step -> { });

        assertFalse(result.published());
        assertEquals(Optional.of("NO_SIZE_GAIN"), result.rejectionCode());
        assertEquals(List.of(38), fixture.encodedCrfs);
        assertNull(fixture.publishedCandidate);
        assertTrue(fixture.closed);
    }

    @Test
    void interruptionBeforePublicationClosesTheStageAndLeavesNoOutput() {
        var fixture = new Fixture();
        fixture.evidence.add(evidence("98", 800, Coverage.FULL_FILE));

        try {
            assertThrows(InterruptedException.class, () -> fixture.converter().convert(SOURCE, DESTINATION, step -> {
                if (step == ConversionStage.PUBLISHING) {
                    Thread.currentThread().interrupt();
                }
            }));
        } finally {
            Thread.interrupted();
        }

        assertNull(fixture.publishedCandidate);
        assertTrue(fixture.closed);
    }

    @Test
    void closesTheStageWhenVerificationFails() {
        var fixture = new Fixture();
        fixture.verificationFailure = new IOException("Verifier unavailable");

        var failure = assertThrows(IOException.class,
                () -> fixture.converter().convert(SOURCE, DESTINATION, step -> { }));

        assertSame(fixture.verificationFailure, failure);
        assertNull(fixture.publishedCandidate);
        assertTrue(fixture.closed);
    }

    @Test
    void reportsCleanupFailureWithoutLosingAnAlreadyPublishedResult() throws Exception {
        var fixture = new Fixture();
        fixture.evidence.add(evidence("97", 800, Coverage.FULL_FILE));
        fixture.cleanupFailure = new IOException("Cleanup unavailable");

        var result = fixture.converter().convert(SOURCE, DESTINATION, step -> { });

        assertTrue(result.published());
        assertTrue(result.cleanupWarning());
        assertEquals(fixture.candidates.getFirst(), fixture.publishedCandidate);
        assertTrue(fixture.closed);
    }

    @Test
    void refusesASourceReplacedWhileTheObserverInspectsIt() {
        var fixture = new Fixture();
        var changed = new ConversionPreflightException(Reason.SOURCE_CHANGED);
        var observer = new ConvertAv1.Observer() {
            @Override
            public void sourceIdentified(Optional<String> sourceSha256) {
                fixture.sourceChangedDuringIdentification = changed;
            }
        };

        assertSame(changed, assertThrows(ConversionPreflightException.class,
                () -> fixture.converter().convertAfterToolCheck(SOURCE, DESTINATION, 95, step -> { }, observer)));
        assertTrue(fixture.sampledCrfs.isEmpty());
        assertTrue(fixture.closed);
    }

    @Test
    void reportsEachIntegralTrialAfterTheSourceFingerprintCheck() throws Exception {
        var fixture = new Fixture();
        fixture.sampleScores.put(38, new BigDecimal("94.99999"));
        fixture.evidence.add(evidence("94.96", 720, Coverage.FULL_FILE));
        fixture.evidence.add(evidence("95.000001", 810, Coverage.FULL_FILE));
        var attempts = new ArrayList<EncodingAttempt>();
        var prepared = new ArrayList<Av1ConversionResult>();
        var sourceHashes = new ArrayList<Optional<String>>();
        var observer = new ConvertAv1.Observer() {
            @Override
            public void sourceIdentified(Optional<String> sourceSha256) {
                assertTrue(attempts.isEmpty());
                sourceHashes.add(sourceSha256);
            }

            @Override
            public void attempted(EncodingAttempt attempt) {
                if (attempt.scope() == Coverage.FULL_FILE) {
                    long previousFull = attempts.stream().filter(previous -> previous.scope() == Coverage.FULL_FILE).count();
                    assertEquals(previousFull + 1, fixture.sourceChecks);
                }
                attempts.add(attempt);
            }

            @Override
            public void beforePublication(CandidateFingerprint candidate, Av1ConversionResult verifiedResult) {
                assertEquals(fixture.candidates.getLast(), candidate.identity().canonicalPath());
                assertEquals(810, candidate.identity().sizeBytes());
                assertEquals("12".repeat(32), candidate.sha256());
                assertEquals(3, attempts.size());
                assertNull(fixture.publishedCandidate);
                assertEquals(1, fixture.sourceChecks);
                prepared.add(verifiedResult);
            }
        };

        var result = fixture.converter().convertAfterToolCheck(SOURCE, DESTINATION, 95, step -> { }, observer);

        assertEquals(List.of(Optional.of("00".repeat(32))), sourceHashes);
        assertEquals(List.of(Coverage.EXCERPTS, Coverage.EXCERPTS, Coverage.FULL_FILE, Coverage.FULL_FILE),
                attempts.stream().map(EncodingAttempt::scope).toList());
        assertEquals(List.of(38, 32, 32, 26), attempts.stream().map(EncodingAttempt::crf).toList());
        assertTrue(attempts.stream().allMatch(attempt -> attempt.preset().equals(OptionalInt.of(8))
                && attempt.recipeId().equals(Optional.of("test-av1-v1")) && !attempt.elapsed().isNegative()));
        assertEquals(List.of(Outcome.REJECTED, Outcome.PASSED, Outcome.REJECTED, Outcome.PASSED),
                attempts.stream().map(EncodingAttempt::outcome).toList());
        assertEquals(Optional.of(new BigDecimal("94.99999")), attempts.getFirst().vmafScore());
        assertEquals(OptionalLong.empty(), attempts.getFirst().candidateBytes());
        var rejected = attempts.get(2);
        assertEquals(Optional.of("BELOW_QUALITY_TARGET"), rejected.outcomeCode());
        assertEquals(OptionalLong.of(1_000), rejected.sourceBytes());
        assertEquals(OptionalLong.of(720), rejected.candidateBytes());
        assertEquals(CheckResult.PASSED, rejected.mediaChecks().get(MediaCheck.TIMELINE));
        assertEquals(OptionalLong.of(50), rejected.measurement().orElseThrow().frameCount());
        var costsBeforePublication = result.costs().stream()
                .filter(cost -> cost.step() != ConversionStage.PUBLISHING).toList();
        assertEquals(List.of(result.withCosts(costsBeforePublication)), prepared);
        assertTrue(fixture.sourceCheckedBeforePublication);
        assertTrue(fixture.closed);
    }

    @Test
    void stopsBeforePublicationWhenWritingTheProofFails() {
        var fixture = new Fixture();
        fixture.evidence.add(evidence("96", 800, Coverage.FULL_FILE));
        var storageFailure = new IOException("Report cannot be stored");
        var observer = new ConvertAv1.Observer() {
            @Override
            public void beforePublication(CandidateFingerprint candidate, Av1ConversionResult verifiedResult) throws IOException {
                throw storageFailure;
            }
        };

        var failure = assertThrows(IOException.class,
                () -> fixture.converter().convertAfterToolCheck(SOURCE, DESTINATION, 95, step -> { }, observer));

        assertSame(storageFailure, failure);
        assertNull(fixture.publishedCandidate);
        assertTrue(fixture.closed);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void distinguishesAnInterruptedWriteFromAnIoFailureUsingTheInterruptFlag(boolean interrupted) {
        var fixture = new Fixture();
        fixture.evidence.add(evidence("96", 800, Coverage.FULL_FILE));
        var writeFailure = new InterruptedIOException("Candidate write stopped");
        var observer = new ConvertAv1.Observer() {
            @Override
            public void beforePublication(CandidateFingerprint candidate, Av1ConversionResult verifiedResult) throws IOException {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
                throw writeFailure;
            }
        };
        Class<? extends Exception> expected = interrupted ? InterruptedException.class : InterruptedIOException.class;
        try {
            var failure = assertThrows(expected,
                    () -> fixture.converter().convertAfterToolCheck(SOURCE, DESTINATION, 95, step -> { }, observer));
            assertSame(writeFailure, interrupted ? failure.getCause() : failure);
        } finally {
            Thread.interrupted();
        }
        assertNull(fixture.publishedCandidate);
        assertTrue(fixture.closed);
    }

    @Test
    void rechecksTheSourceAfterPreparingPublicationAndDoesNotPublishAChangedInput() {
        var fixture = new Fixture();
        fixture.evidence.add(evidence("96", 800, Coverage.FULL_FILE));
        var attempts = new ArrayList<EncodingAttempt>();
        var observer = new ConvertAv1.Observer() {
            @Override
            public void attempted(EncodingAttempt attempt) {
                attempts.add(attempt);
            }

            @Override
            public void beforePublication(CandidateFingerprint candidate, Av1ConversionResult verifiedResult) {
                fixture.sourceCheckFailure = new IOException("Source changed during preparation");
            }
        };

        var failure = assertThrows(IOException.class,
                () -> fixture.converter().convertAfterToolCheck(SOURCE, DESTINATION, 95, step -> { }, observer));

        assertSame(fixture.sourceCheckFailure, failure);
        assertTrue(attempts.stream().noneMatch(attempt -> attempt.scope() == Coverage.FULL_FILE));
        assertNull(fixture.publishedCandidate);
        assertTrue(fixture.closed);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reportsAFullVerificationFailureWithoutRecordingAQualityScore(boolean sourceChanged) {
        var fixture = new Fixture();
        IOException expected;
        if (sourceChanged) {
            expected = new ConversionPreflightException(Reason.SOURCE_CHANGED);
            fixture.sourceChangedDuringVerification = expected;
            fixture.evidence.add(evidence("96", 800, Coverage.FULL_FILE));
        } else {
            expected = new IOException("Verifier unavailable");
            fixture.verificationFailure = expected;
        }
        var attempts = new ArrayList<EncodingAttempt>();
        var observer = new ConvertAv1.Observer() {
            @Override
            public void attempted(EncodingAttempt attempt) {
                attempts.add(attempt);
            }
        };

        var failure = assertThrows(IOException.class,
                () -> fixture.converter().convertAfterToolCheck(SOURCE, DESTINATION, 95, step -> { }, observer));

        assertSame(expected, failure);
        assertEquals(2, attempts.size());
        assertEquals(Coverage.FULL_FILE, attempts.getLast().scope());
        assertEquals(Outcome.FAILED, attempts.getLast().outcome());
        assertEquals(Optional.of("VERIFICATION_ERROR"), attempts.getLast().outcomeCode());
        assertEquals(Optional.of("test-av1-v1"), attempts.getLast().recipeId());
        assertTrue(attempts.getLast().vmafScore().isEmpty());
        assertNull(fixture.publishedCandidate);
    }

    @Test
    void recordsTheInterruptedTrialWithAnAvailableJournalThread() {
        var fixture = new Fixture();
        fixture.interruptDuringSample = true;
        var attempts = new ArrayList<EncodingAttempt>();
        var observer = new ConvertAv1.Observer() {
            @Override
            public void attempted(EncodingAttempt attempt) {
                assertFalse(Thread.currentThread().isInterrupted());
                attempts.add(attempt);
            }
        };

        try {
            assertThrows(InterruptedException.class,
                    () -> fixture.converter().convertAfterToolCheck(SOURCE, DESTINATION, 95, step -> { }, observer));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        assertEquals(1, attempts.size());
        assertEquals(Outcome.INTERRUPTED, attempts.getFirst().outcome());
        assertEquals(Optional.of("INTERRUPTED"), attempts.getFirst().outcomeCode());
        assertEquals(Optional.of("test-av1-v1"), attempts.getFirst().recipeId());
        assertTrue(attempts.getFirst().measurement().isEmpty());
        assertNull(fixture.publishedCandidate);
    }

    private static PublicationEvidence evidence(String score, long candidateBytes, Coverage coverage) {
        var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
        for (var check : MediaCheck.values()) {
            checks.put(check, CheckResult.PASSED);
        }
        var measurement = new VmafMeasurement("vmaf", "0.6.1", new BigDecimal(score), coverage, OptionalLong.of(50));
        return new PublicationEvidence(1_000, candidateBytes, Optional.of(measurement), checks, Optional.empty(),
                OptionalLong.of(50), Optional.of(new ChromaMeasurement(50, BigDecimal.valueOf(42), BigDecimal.valueOf(42))));
    }

    private static final class Fixture implements Av1Encoder, Av1Verifier, ConversionWorkspace, ConversionWorkspace.Staging {
        private final HashMap<Integer, BigDecimal> sampleScores = new HashMap<>();
        private final List<Integer> sampledCrfs = new ArrayList<>();
        private final List<Integer> encodedCrfs = new ArrayList<>();
        private final List<Path> candidates = new ArrayList<>();
        private final List<Path> discardedCandidates = new ArrayList<>();
        private final ArrayDeque<PublicationEvidence> evidence = new ArrayDeque<>();
        private Av1Encoder.Recipe recipe = new Av1Encoder.Recipe(OptionalInt.of(8), Optional.of("test-av1-v1"));
        private EncodingToolStatus toolStatus =
                new EncodingToolStatus(Optional.of("8.1.4"), Optional.of("8.1.4"), true, true);
        private IOException toolCheckFailure;
        private int toolChecks;
        private int samplePreparations;
        private int boundedPreparations;
        private boolean boundedAnalysis;
        private AnalysisBudgetExceededException analysisLimit;
        private BigDecimal defaultSampleScore = BigDecimal.valueOf(96);
        private Path publishedCandidate;
        private long encodedCandidateBytes;
        private IOException verificationFailure;
        private IOException sourceChangedDuringIdentification;
        private IOException sourceChangedDuringVerification;
        private IOException sourceCheckFailure;
        private IOException cleanupFailure;
        private boolean interruptDuringSample;
        private boolean verificationCompleted;
        private boolean sourceChecked;
        private int sourceChecks;
        private boolean sourceCheckedBeforePublication;
        private boolean opened;
        private boolean closed;

        private ConvertAv1 converter() {
            return new ConvertAv1(this, this, this, this::inspectTools);
        }

        private EncodingToolStatus inspectTools() throws IOException {
            toolChecks++;
            if (toolCheckFailure != null) {
                throw toolCheckFailure;
            }
            return toolStatus;
        }

        @Override
        public BigDecimal sampleScore(Path source, Duration duration, Path directory, int crf)
                throws InterruptedException {
            sampledCrfs.add(crf);
            if (interruptDuringSample) {
                Thread.currentThread().interrupt();
                throw new InterruptedException("Sampling stopped");
            }
            return sampleScores.getOrDefault(crf, defaultSampleScore);
        }

        @Override
        public PreparedSamples prepareSamples(Path source, Duration duration, Path directory)
                throws IOException, InterruptedException {
            samplePreparations++;
            return Av1Encoder.super.prepareSamples(source, duration, directory);
        }

        @Override
        public PreparedSamples prepareBoundedSamples(Path source, Duration duration, Path directory, VideoTreatment treatment)
                throws IOException {
            boundedPreparations++;
            if (analysisLimit != null) {
                throw analysisLimit;
            }
            return crf -> sample(source, duration, directory, crf);
        }

        @Override
        public OptionalInt preset() {
            return OptionalInt.of(8);
        }

        @Override
        public Av1Encoder.Recipe recipe(Path source, Path directory) {
            return recipe;
        }

        @Override
        public void encode(Path source, Path candidate, int crf) {
            encodedCrfs.add(crf);
            candidates.add(candidate);
            encodedCandidateBytes = evidence.isEmpty() ? 800 : evidence.getFirst().candidateBytes();
        }

        @Override
        public Duration validateSource(Path source, Path directory) {
            return Duration.ofSeconds(15);
        }

        @Override
        public PreparedSource prepareAnalysis(Path source, Path directory, AudioMode mode, VideoTreatment treatment)
                throws IOException, InterruptedException {
            if (!boundedAnalysis) {
                return Av1Verifier.super.prepareAnalysis(source, directory, mode, treatment);
            }
            return new PreparedSource() {
                @Override
                public Duration duration() {
                    return Duration.ofMinutes(3);
                }

                @Override
                public boolean boundedPreflight() {
                    return true;
                }

                @Override
                public PublicationEvidence verify(Path candidate) {
                    throw new AssertionError("An indicative inspection cannot verify a publication.");
                }
            };
        }

        @Override
        public PublicationEvidence verify(Path source, Path candidate, Path directory) throws IOException {
            if (verificationFailure != null) {
                throw verificationFailure;
            }
            var result = evidence.removeFirst();
            verificationCompleted = true;
            return result;
        }

        @Override
        public Staging open(Path source, Path destination) {
            opened = true;
            return this;
        }

        @Override
        public SourceStaging openAnalysis(Path source) {
            return new SourceStaging() {
                @Override
                public Path directory() {
                    return Fixture.this.directory();
                }

                @Override
                public void checkSource() throws IOException {
                    Fixture.this.checkSource();
                }

                @Override
                public void close() throws IOException {
                    Fixture.this.close();
                }
            };
        }

        @Override
        public Path directory() {
            return Path.of("staging").toAbsolutePath();
        }

        @Override
        public Optional<String> sourceSha256() {
            return Optional.of("00".repeat(32));
        }

        @Override
        public void checkSource() throws IOException {
            if (sourceCheckFailure != null) {
                throw sourceCheckFailure;
            }
            sourceChecked = true;
            sourceChecks++;
        }

        @Override
        public void checkSourceIdentity() throws IOException {
            if (sourceChangedDuringIdentification != null) {
                throw sourceChangedDuringIdentification;
            }
            if (verificationCompleted && sourceChangedDuringVerification != null) {
                throw sourceChangedDuringVerification;
            }
        }

        @Override
        public void discard(Path candidate) {
            discardedCandidates.add(candidate);
        }

        @Override
        public CandidateFingerprint fingerprintCandidate(Path candidate, Consumer<ReadProgress> progress) {
            progress.accept(new ReadProgress(0, encodedCandidateBytes, Duration.ZERO));
            progress.accept(new ReadProgress(encodedCandidateBytes, encodedCandidateBytes, Duration.ofMillis(1)));
            var identity = new FileIdentity(candidate, Optional.empty(), encodedCandidateBytes, Instant.EPOCH, Instant.EPOCH);
            return new CandidateFingerprint(identity, "12".repeat(32));
        }

        @Override
        public void publish(CandidateFingerprint candidate) {
            sourceCheckedBeforePublication = sourceChecked;
            publishedCandidate = candidate.identity().canonicalPath();
        }

        @Override
        public void close() throws IOException {
            closed = true;
            if (cleanupFailure != null) {
                throw cleanupFailure;
            }
        }
    }
}
