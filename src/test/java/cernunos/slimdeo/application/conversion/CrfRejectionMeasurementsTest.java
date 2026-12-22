// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.conversion.CrfRejectionMeasurements.Kind;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Attempt;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Origin;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Outcome;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Phase;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Reason;
import cernunos.slimdeo.domain.quality.PublicationDecision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class CrfRejectionMeasurementsTest {
    @Test
    void retainsTheWholeNearTargetSmallerTrialAcrossALessInformativeLastTry() {
        var exhausted = result(24, "94.012031", 18_733_337, PublicationDecision.BELOW_QUALITY_TARGET);
        var smaller = result(21, "94.738727", 23_543_186, PublicationDecision.BELOW_QUALITY_TARGET);
        var larger = result(19, "95.23972", 28_007_496, PublicationDecision.NO_SIZE_GAIN);
        var neither = result(20, "94.949999", 25_535_395, PublicationDecision.BELOW_QUALITY_TARGET);

        assertSame(smaller, CrfRejectionMeasurements.prefer(smaller, exhausted));
        assertSame(smaller, CrfRejectionMeasurements.prefer(larger, smaller));
        assertSame(smaller, CrfRejectionMeasurements.prefer(smaller, neither));
        assertSame(larger, CrfRejectionMeasurements.prefer(larger, neither));
    }

    @Test
    void keepsAStructuralBlockerVisibleAndRanksDoubleMissesBySize() {
        var bigger = result(19, "94.98", 28_007_496, PublicationDecision.BELOW_QUALITY_TARGET);
        var smaller = result(20, "94.949999", 25_535_395, PublicationDecision.BELOW_QUALITY_TARGET);
        var structural = result(21, "98.7", 23_543_186, PublicationDecision.TIMELINE_CHANGED);

        assertSame(smaller, CrfRejectionMeasurements.prefer(null, smaller));
        assertSame(smaller, CrfRejectionMeasurements.prefer(bigger, smaller));
        assertSame(structural, CrfRejectionMeasurements.prefer(smaller, structural));
    }

    @Test
    void summarizesOnlyConsistentWholeFileMeasurementsAndKeepsTheStrictThresholds() {
        var existing = result(21, "94.738727", 23_543_186, PublicationDecision.BELOW_QUALITY_TARGET);
        var attempts = List.of(
                attempt(Phase.FULL_FILE, 21, "94.738727", 23_543_186, Outcome.MISSED, Outcome.MET),
                attempt(Phase.FULL_FILE, 19, "95.23972", 28_007_496, Outcome.MET, Outcome.MISSED),
                attempt(Phase.FULL_FILE, 20, "94.949999", 25_535_395, Outcome.MISSED, Outcome.MISSED),
                attempt(Phase.FULL_FILE, 13, "95", existing.sourceBytes(), Outcome.MET, Outcome.MISSED),
                attempt(Phase.FULL_FILE, 11, "94.99", 20_000_000, Outcome.UNKNOWN, Outcome.MET),
                attempt(Phase.FULL_FILE, 8, "94.999999", 20_000_000, Outcome.MET, Outcome.MET),
                attempt(Phase.EXCERPTS, 7, "94.99", 20_000_000, Outcome.MISSED, Outcome.MET));
        var withTrace = existing.withSearchTrace(new CrfSearchTrace(Origin.HISTORY, attempts,
                Reason.STOP_CONFLICTING_CONSTRAINTS));

        var measurements = CrfRejectionMeasurements.summarize(withTrace);

        assertEquals(List.of(Kind.SMALLER_BELOW_TARGET, Kind.TARGET_MET_NO_SAVING, Kind.BELOW_TARGET_NO_SAVING),
                measurements.stream().map(CrfRejectionMeasurements.Measurement::kind).toList());
        assertEquals(List.of(21, 13, 20), measurements.stream().map(CrfRejectionMeasurements.Measurement::crf).toList());
    }

    private static Av1ConversionResult result(int crf, String score, long bytes, PublicationDecision reason) {
        return new Av1ConversionResult(Path.of("candidate.mkv"), 95, crf, Optional.of(new BigDecimal(score)),
                24_743_529, bytes, Optional.of(reason.name()), false);
    }

    private static Attempt attempt(Phase phase, int crf, String score, long bytes, Outcome quality, Outcome size) {
        return new Attempt(phase, crf, Optional.of(new BigDecimal(score)), OptionalLong.of(bytes), quality, size,
                OptionalInt.empty(), Reason.STOP_CONFLICTING_CONSTRAINTS, OptionalLong.empty());
    }
}
