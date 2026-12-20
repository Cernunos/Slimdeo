// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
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

        assertEquals(4, search.maximumAttempts());
        assertEquals(OptionalInt.of(10), measure(search, 15, "94.287831", 101_414_852));
        assertEquals(OptionalInt.of(12), measure(search, 10, "95.85", 150_000_000));
        assertEquals(OptionalInt.empty(), measure(search, 12, "95.000000", 132_000_000));
    }

    @Test
    void testsTheRemainingSettingIfTheMidpointFails() {
        var search = new FullFileCrfSearch(GRID, 15, QualityTarget.VMAF_95, true);

        assertEquals(OptionalInt.of(10), measure(search, 15, "94.287831", 101_414_852));
        assertEquals(OptionalInt.of(12), measure(search, 10, "95.85", 150_000_000));
        assertEquals(OptionalInt.of(11), measure(search, 12, "94.999999", 130_000_000));
        assertEquals(OptionalInt.empty(), measure(search, 11, "95.62", 140_000_000));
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
                evidence("96.00", 110_000_000)));
    }

    @Test
    void keepsTheConfiguredRetryForAnEncoderWithoutAdaptiveSupport() {
        var search = new FullFileCrfSearch(GRID, 17, QualityTarget.VMAF_95, false);

        assertEquals(2, search.maximumAttempts());
        assertEquals(OptionalInt.of(15), measure(search, 17, "94.287831", 100_000_000));
        assertEquals(OptionalInt.empty(), measure(search, 15, "94.62", 120_000_000));
    }

    private static OptionalInt measure(FullFileCrfSearch search, int crf, String score, long bytes) {
        var evidence = evidence(score, bytes);
        var decision = PublicationPolicy.assess(QualityTarget.VMAF_95, evidence);
        return search.next(crf, decision, evidence);
    }

    private static PublicationEvidence evidence(String score, long bytes) {
        var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
        for (var check : MediaCheck.values()) {
            checks.put(check, CheckResult.PASSED);
        }
        var frames = OptionalLong.of(1_309);
        var quality = new VmafMeasurement("vmaf", "vmaf_v0.6.1", new BigDecimal(score), Coverage.FULL_FILE, frames);
        var chroma = new ChromaMeasurement(frames.orElseThrow(), BigDecimal.valueOf(53), BigDecimal.valueOf(53));
        return new PublicationEvidence(SOURCE_BYTES, bytes, Optional.of(quality), checks, Optional.of("aac"),
                frames, Optional.of(chroma));
    }
}
