// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import io.github.cernunos.slimdeo.application.ConversionPreflightException.Reason;
import io.github.cernunos.slimdeo.domain.PublicationEvidence;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.CheckResult;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.MediaCheck;
import io.github.cernunos.slimdeo.domain.VmafMeasurement;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;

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
        var steps = new ArrayList<ConvertAv1.Step>();

        var failure = assertThrows(ConversionPreflightException.class,
                () -> fixture.converter().convert(SOURCE, DESTINATION, steps::add));

        assertEquals(reason, failure.reason());
        assertEquals(List.of(ConvertAv1.Step.VALIDATING), steps);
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

    @ParameterizedTest
    @CsvSource({"95,94.99", "97,96.99", "99,98.99"})
    void appliesTheChosenTargetToSamplingAndToWholeVideoRetries(int target, String belowTarget) throws Exception {
        var fixture = new Fixture();
        fixture.sampleScores.put(38, new BigDecimal(belowTarget));
        fixture.defaultSampleScore = BigDecimal.valueOf(target);
        fixture.evidence.add(evidence(belowTarget, 720, Coverage.FULL_FILE));
        fixture.evidence.add(evidence(Integer.toString(target), 810, Coverage.FULL_FILE));

        var result = fixture.converter().convert(SOURCE, DESTINATION, target, step -> { });

        assertTrue(result.published());
        assertEquals(target, result.targetVmaf());
        assertEquals(26, result.crf());
        assertEquals(List.of(38, 32), fixture.sampledCrfs);
        assertEquals(List.of(32, 26), fixture.encodedCrfs);
        assertEquals(List.of(fixture.candidates.getFirst()), fixture.discardedCandidates);
        assertEquals(fixture.candidates.getLast(), fixture.publishedCandidate);
        assertTrue(fixture.closed);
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
                if (step == ConvertAv1.Step.PUBLISHING) {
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

    private static PublicationEvidence evidence(String score, long candidateBytes, Coverage coverage) {
        var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
        for (var check : MediaCheck.values()) {
            checks.put(check, CheckResult.PASSED);
        }
        var measurement = new VmafMeasurement("vmaf", "0.6.1", new BigDecimal(score), coverage);
        return new PublicationEvidence(1_000, candidateBytes, Optional.of(measurement), checks);
    }

    private static final class Fixture implements Av1Encoder, Av1Verifier, ConversionWorkspace, ConversionWorkspace.Staging {
        private final HashMap<Integer, BigDecimal> sampleScores = new HashMap<>();
        private final List<Integer> sampledCrfs = new ArrayList<>();
        private final List<Integer> encodedCrfs = new ArrayList<>();
        private final List<Path> candidates = new ArrayList<>();
        private final List<Path> discardedCandidates = new ArrayList<>();
        private final ArrayDeque<PublicationEvidence> evidence = new ArrayDeque<>();
        private EncodingToolStatus toolStatus =
                new EncodingToolStatus(Optional.of("8.1.4"), Optional.of("8.1.4"), true, true);
        private IOException toolCheckFailure;
        private int toolChecks;
        private BigDecimal defaultSampleScore = BigDecimal.valueOf(96);
        private Path publishedCandidate;
        private IOException verificationFailure;
        private IOException cleanupFailure;
        private boolean sourceChecked;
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
        public BigDecimal sampleScore(Path source, Duration duration, Path directory, int crf) {
            sampledCrfs.add(crf);
            return sampleScores.getOrDefault(crf, defaultSampleScore);
        }

        @Override
        public void encode(Path source, Path candidate, int crf) {
            encodedCrfs.add(crf);
            candidates.add(candidate);
        }

        @Override
        public Duration validateSource(Path source, Path directory) {
            return Duration.ofSeconds(15);
        }

        @Override
        public PublicationEvidence verify(Path source, Path candidate, Path directory) throws IOException {
            if (verificationFailure != null) {
                throw verificationFailure;
            }
            return evidence.removeFirst();
        }

        @Override
        public Staging open(Path source, Path destination) {
            opened = true;
            return this;
        }

        @Override
        public Path directory() {
            return Path.of("staging").toAbsolutePath();
        }

        @Override
        public void checkSource() {
            sourceChecked = true;
        }

        @Override
        public void discard(Path candidate) {
            discardedCandidates.add(candidate);
        }

        @Override
        public void publish(Path candidate) {
            sourceCheckedBeforePublication = sourceChecked;
            publishedCandidate = candidate;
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
