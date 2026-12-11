// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.CheckResult;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.MediaCheck;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PublicationPolicyTest {
    @ParameterizedTest
    @CsvSource({"VMAF_95, 95.000", "VMAF_98, 98", "VMAF_99, 99.0"})
    void acceptsTheExactThresholdWhenAllOtherCriteriaPass(QualityTarget target, String score) {
        var evidence = evidence(1_000, 900, measurement(score, Coverage.FULL_FILE));

        assertEquals(PublicationDecision.ELIGIBLE, PublicationPolicy.assess(target, evidence));
    }

    @ParameterizedTest
    @CsvSource({"VMAF_95, 94.99", "VMAF_98, 97.99", "VMAF_99, 98.99"})
    void comparesTheUnroundedScore(QualityTarget target, String score) {
        var evidence = evidence(1_000, 900, measurement(score, Coverage.FULL_FILE));

        assertEquals(PublicationDecision.BELOW_QUALITY_TARGET, PublicationPolicy.assess(target, evidence));
    }

    @Test
    void rejectsAScoreFromExcerptsEvenAt100() {
        var evidence = evidence(1_000, 900, measurement("100", Coverage.EXCERPTS));

        assertEquals(PublicationDecision.PARTIAL_VMAF_MEASUREMENT, PublicationPolicy.assess(QualityTarget.VMAF_95, evidence));
    }

    @Test
    void rejectsMissingQualityEvidence() {
        var evidence = new PublicationEvidence(1_000, 900, Optional.empty(), passedChecks());

        assertEquals(PublicationDecision.MISSING_VMAF_MEASUREMENT, PublicationPolicy.assess(QualityTarget.VMAF_95, evidence));
    }

    @Test
    void rejectsAnUnverifiedOrOmittedCheck() {
        var checks = passedChecks();
        checks.put(MediaCheck.TRACKS, CheckResult.NOT_VERIFIED);
        var unverified = new PublicationEvidence(1_000, 900, Optional.of(measurement("98", Coverage.FULL_FILE)), checks);
        checks.remove(MediaCheck.TRACKS);
        var omitted = new PublicationEvidence(1_000, 900, unverified.measurement(), checks);

        assertEquals(PublicationDecision.INCOMPLETE_MEDIA_CHECKS, PublicationPolicy.assess(QualityTarget.VMAF_95, unverified));
        assertEquals(PublicationDecision.INCOMPLETE_MEDIA_CHECKS, PublicationPolicy.assess(QualityTarget.VMAF_95, omitted));
    }

    @ParameterizedTest
    @CsvSource({"READABILITY, UNREADABLE_CANDIDATE", "DIMENSIONS, DIMENSIONS_CHANGED", "TIMELINE, TIMELINE_CHANGED",
            "COLOR, COLOR_CHANGED", "TRACKS, TRACKS_CHANGED"})
    void rejectsEachFailedCheckWithItsOwnReason(MediaCheck check, PublicationDecision decision) {
        var checks = passedChecks();
        checks.put(check, CheckResult.FAILED);
        var evidence = new PublicationEvidence(1_000, 900, Optional.of(measurement("98", Coverage.FULL_FILE)), checks);

        assertEquals(decision, PublicationPolicy.assess(QualityTarget.VMAF_95, evidence));
    }

    @ParameterizedTest
    @ValueSource(longs = {1_000, 1_001})
    void rejectsAFileThatDoesNotSaveSpace(long candidateBytes) {
        var evidence = evidence(1_000, candidateBytes, measurement("98", Coverage.FULL_FILE));

        assertEquals(PublicationDecision.NO_SIZE_GAIN, PublicationPolicy.assess(QualityTarget.VMAF_95, evidence));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0.01", "100.01"})
    void rejectsScoresOutsideTheSupportedRange(String score) {
        assertThrows(IllegalArgumentException.class, () -> measurement(score, Coverage.FULL_FILE));
    }

    @Test
    void requiresAnIdentifiedVersionOfTheVmafModel() {
        assertThrows(IllegalArgumentException.class,
                () -> new VmafMeasurement("vmaf", " ", BigDecimal.valueOf(98), Coverage.FULL_FILE));
    }

    @Test
    void requiresPositiveMeasuredFileSizes() {
        var measurement = measurement("98", Coverage.FULL_FILE);

        assertThrows(IllegalArgumentException.class, () -> evidence(0, 900, measurement));
        assertThrows(IllegalArgumentException.class, () -> evidence(1_000, 0, measurement));
    }

    private static PublicationEvidence evidence(long sourceBytes, long candidateBytes, VmafMeasurement measurement) {
        return new PublicationEvidence(sourceBytes, candidateBytes, Optional.of(measurement), passedChecks());
    }

    private static VmafMeasurement measurement(String score, Coverage coverage) {
        return new VmafMeasurement("vmaf", "0.6.1", new BigDecimal(score), coverage);
    }

    private static EnumMap<MediaCheck, CheckResult> passedChecks() {
        var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
        for (var check : MediaCheck.values()) {
            checks.put(check, CheckResult.PASSED);
        }
        return checks;
    }
}
