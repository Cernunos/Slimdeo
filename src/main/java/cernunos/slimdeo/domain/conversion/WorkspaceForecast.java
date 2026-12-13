// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.domain.conversion;

import java.time.Duration;
import java.util.Objects;

/** Expected upper sizes for a conversion. The work peak already includes its candidate. */
public record WorkspaceForecast(long workPeakBytes, long retainedOutputBytes) {
    public WorkspaceForecast {
        if (workPeakBytes <= 0 || retainedOutputBytes < 0 || retainedOutputBytes > workPeakBytes) {
            throw new IllegalArgumentException("Expected a positive peak including the retained output");
        }
    }

    public enum Profile { H264_MP4_SILENT, H264_MATROSKA_AAC_32_KHZ }

    /** Observations from the completed source inspection used for the qualified MKV projection. */
    public record Sample(Profile profile, long frameCount, Duration duration, int width, int height) {
        public Sample {
            Objects.requireNonNull(profile);
            if (frameCount <= 0 || !duration.isPositive() || width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Expected inspected video timing and dimensions");
            }
        }
    }
}
