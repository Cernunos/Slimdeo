// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Reason;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FullFileCrfSearchTest {
    private static final long SOURCE_BYTES = 178_423_106;
    private static final List<Integer> GRID = List.of(38, 32, 26, 20, 17, 15);

    @Test
    void movesBeyondTheGridAndRefinesBetweenFullFileMeasurements() {
        var search = new FullFileCrfSearch(GRID, 15, QualityTarget.VMAF_95, true);

        assertEquals(5, search.maximumAttempts());
        assertEquals(OptionalInt.of(10), measure(search, 15, "94.287831", 101_414_852));
        assertEquals(OptionalInt.of(12), measure(search, 10, "95.85", 150_000_000));
        assertEquals(OptionalInt.empty(), measure(search, 12, "95.000000", 132_000_000));
        assertEquals(Reason.TARGET_MARGIN, search.lastReason());
    }

    @Test
    void testsTheRemainingSettingIfTheMidpointFails() {
        var search = new FullFileCrfSearch(GRID, 15, QualityTarget.VMAF_95, true);

        assertEquals(OptionalInt.of(10), measure(search, 15, "94.287831", 101_414_852));
        assertEquals(OptionalInt.of(12), measure(search, 10, "95.85", 150_000_000));
        assertEquals(OptionalInt.of(11), measure(search, 12, "94.999999", 130_000_000));
        assertEquals(OptionalInt.empty(), measure(search, 11, "95.62", 140_000_000));
        assertEquals(Reason.BUDGET_EXHAUSTED, search.lastReason());
    }

    @Test
    void probesInsideTheTwoReportedPixel6037Measurements() {
        var search = new FullFileCrfSearch(GRID, 14, QualityTarget.VMAF_95, true);
        long source = 24_743_529;

        // Feed the two separately reported measurements to exercise the interval, without assuming the actual trace.
        assertEquals(OptionalInt.of(19), measure(search, 14, "96.477141", source, 43_438_222));
        assertEquals(Reason.SIZE_EXCESS, search.lastReason());
        assertEquals(OptionalInt.of(19), measure(search, 24, "94.012031", source, 18_733_337));
        assertEquals(Reason.MEASURED_BRACKET, search.lastReason());
    }

    @Test
    void probesInsideTheTwoReportedPixel6945Measurements() {
        var search = new FullFileCrfSearch(GRID, 31, QualityTarget.VMAF_95, true);
        long source = 36_166_175;

        assertEquals(OptionalInt.of(26), measure(search, 31, "93.98829", source, 28_017_773));
        assertEquals(Reason.QUALITY_SHORTFALL, search.lastReason());
        assertEquals(OptionalInt.of(28), measure(search, 26, "95.489716", source, 42_029_783));
        assertEquals(Reason.MEASURED_BRACKET, search.lastReason());
    }

    @Test
    void stopsDirectionalSearchWhenPixel3941MissesBothConstraints() {
        var search = new FullFileCrfSearch(GRID, 23, QualityTarget.VMAF_95, true);
        var evidence = evidence("94.916653", 26_499_451, 33_528_613);
        var decision = PublicationPolicy.assess(QualityTarget.VMAF_95, evidence);

        assertEquals(PublicationDecision.BELOW_QUALITY_TARGET, decision);
        assertEquals(OptionalInt.empty(), search.next(23, decision, evidence));
        assertEquals(Reason.STOP_CONFLICTING_CONSTRAINTS, search.lastReason());
    }

    @Test
    void preservesAnOpenMeasuredIntervalWhenAnIndependentObservationMissesBothConstraints() {
        var search = new FullFileCrfSearch(GRID, 31, QualityTarget.VMAF_95, true);
        long source = 36_166_175;

        assertEquals(OptionalInt.of(26), measure(search, 31, "93.98829", source, 28_017_773));
        assertEquals(OptionalInt.of(28), measure(search, 26, "95.489716", source, 42_029_783));
        // A hypothetical nonmonotone measurement outside the interval must not erase the known endpoints.
        assertEquals(OptionalInt.of(28), measure(search, 34, "94.8", source, 37_000_000));
        assertEquals(Reason.MEASURED_BRACKET, search.lastReason());
    }

    @Test
    void allowsOneExtraProbeOfAnOpenIntervalWithoutAWinner() {
        var search = new FullFileCrfSearch(GRID, 38, QualityTarget.VMAF_95, true);

        assertEquals(OptionalInt.of(33), measure(search, 38, "91.5", 80_000_000));
        assertEquals(OptionalInt.of(28), measure(search, 33, "93.0", 90_000_000));
        assertEquals(OptionalInt.of(23), measure(search, 28, "94.2", 100_000_000));
        assertEquals(OptionalInt.of(25), measure(search, 23, "95.5", 180_000_000));
        assertEquals(Reason.EXTRA_BRACKET_PROBE, search.lastReason());
        assertEquals(OptionalInt.empty(), measure(search, 25, "94.9", 170_000_000));
        assertEquals(Reason.BUDGET_EXHAUSTED, search.lastReason());
    }

    @Test
    void keepsTheStandardBudgetWhenQualityMeasurementsProvideNoSizeBoundary() {
        var search = new FullFileCrfSearch(GRID, 38, QualityTarget.VMAF_95, true);

        assertEquals(OptionalInt.of(33), measure(search, 38, "91.5", 80_000_000));
        assertEquals(OptionalInt.of(28), measure(search, 33, "93.0", 90_000_000));
        assertEquals(OptionalInt.of(23), measure(search, 28, "94.2", 100_000_000));
        assertEquals(OptionalInt.empty(), measure(search, 23, "94.9", 140_000_000));
        assertEquals(Reason.BUDGET_EXHAUSTED, search.lastReason());
    }

    @Test
    void respondsToNoSizeGainAndRefinesBetweenConflictingObservations() {
        var search = new FullFileCrfSearch(GRID, 10, QualityTarget.VMAF_95, true);

        assertEquals(OptionalInt.of(15), measure(search, 10, "96.25", 179_000_000));
        assertEquals(OptionalInt.of(12), measure(search, 15, "94.287831", 101_414_852));
        assertEquals(OptionalInt.empty(), measure(search, 12, "95.03", 132_000_000));
    }

    @Test
    void stopsAtNativeBoundsOrAnIndependentVerificationFailure() {
        var low = new FullFileCrfSearch(GRID, 1, QualityTarget.VMAF_95, true);
        var high = new FullFileCrfSearch(GRID, 63, QualityTarget.VMAF_95, true);
        var structural = new FullFileCrfSearch(GRID, 15, QualityTarget.VMAF_95, true);

        assertEquals(OptionalInt.empty(), measure(low, 1, "94.60", 110_000_000));
        assertEquals(OptionalInt.empty(), measure(high, 63, "95.30", 179_000_000));
        assertEquals(OptionalInt.empty(), structural.next(15, PublicationDecision.TIMELINE_CHANGED,
                evidence("96.00", SOURCE_BYTES, 110_000_000)));
        assertEquals(Reason.VERIFICATION_FAILED, structural.lastReason());
    }

    @Test
    void keepsTheConfiguredRetryForAnEncoderWithoutAdaptiveSupport() {
        var search = new FullFileCrfSearch(GRID, 17, QualityTarget.VMAF_95, false);

        assertEquals(2, search.maximumAttempts());
        assertEquals(OptionalInt.of(15), measure(search, 17, "94.287831", 100_000_000));
        assertEquals(Reason.LEGACY_ORDER, search.lastReason());
        assertEquals(OptionalInt.empty(), measure(search, 15, "94.62", 120_000_000));
    }

    private static OptionalInt measure(FullFileCrfSearch search, int crf, String score, long bytes) {
        return measure(search, crf, score, SOURCE_BYTES, bytes);
    }

    private static OptionalInt measure(FullFileCrfSearch search, int crf, String score, long sourceBytes,
                                       long candidateBytes) {
        var evidence = evidence(score, sourceBytes, candidateBytes);
        var decision = PublicationPolicy.assess(QualityTarget.VMAF_95, evidence);
        return search.next(crf, decision, evidence);
    }

    private static PublicationEvidence evidence(String score, long sourceBytes, long candidateBytes) {
        var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
        for (var check : MediaCheck.values()) {
            checks.put(check, CheckResult.PASSED);
        }
        var frames = OptionalLong.of(1_309);
        var quality = new VmafMeasurement("vmaf", "vmaf_v0.6.1", new BigDecimal(score), Coverage.FULL_FILE, frames);
        var chroma = new ChromaMeasurement(frames.orElseThrow(), BigDecimal.valueOf(53), BigDecimal.valueOf(53));
        return new PublicationEvidence(sourceBytes, candidateBytes, Optional.of(quality), checks, Optional.of("aac"),
                frames, Optional.of(chroma));
    }
}
