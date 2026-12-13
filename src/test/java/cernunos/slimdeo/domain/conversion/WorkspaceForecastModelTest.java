// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.domain.conversion;

import java.time.Duration;
import java.util.Optional;
import cernunos.slimdeo.domain.conversion.WorkspaceForecast.Profile;
import cernunos.slimdeo.domain.conversion.WorkspaceForecast.Sample;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorkspaceForecastModelTest {
    @Test
    void comparesSamplingWithFullVerificationAndCapsTheRetainedOutputAtAStrictGain() {
        var silent = new Sample(Profile.H264_MP4_SILENT, 30, Duration.ofMillis(1200), 128, 96);
        assertEquals(Optional.of(new WorkspaceForecast(176434, 18527)),
                WorkspaceForecastModel.estimate(silent, 95, 109384, 15186, 193127, 15186, 18527));

        var copiedAudio = new Sample(Profile.H264_MATROSKA_AAC_32_KHZ, 128, Duration.ofMillis(12800), 128, 96);
        assertEquals(Optional.of(new WorkspaceForecast(548334, 99999)),
                WorkspaceForecastModel.estimate(copiedAudio, 95, 473761, 11952, 100000, 120263, 125422));
    }

    @Test
    void abstainsForAnotherTargetMissingEvidenceOverflowAndUnqualifiedMedia() {
        var silent = new Sample(Profile.H264_MP4_SILENT, 30, Duration.ofMillis(1200), 128, 96);
        var outside = new Sample(Profile.H264_MP4_SILENT, 30, Duration.ofMillis(1200), 1920, 1080);
        assertEquals(Optional.empty(), WorkspaceForecastModel.estimate(silent, 97, 5000, 100, 1000, 500, 600));
        assertEquals(Optional.empty(), WorkspaceForecastModel.estimate(silent, 95, 0, 100, 1000, 500, 600));
        assertEquals(Optional.empty(), WorkspaceForecastModel.estimate(silent, 95, Long.MAX_VALUE, 100, 1000, 500, 600));
        assertEquals(Optional.empty(), WorkspaceForecastModel.estimate(outside, 95, 5000, 100, 1000, 500, 600));
    }
}
