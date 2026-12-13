// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.time.Duration;
import cernunos.slimdeo.domain.quality.PassageQuality;

/** Whole-video frame statistics with positions relative to the first video frame. */
public record PassageReport(BigDecimal percentile5, BigDecimal worstScore, Duration start, Duration duration,
                            long firstFrame, long frameCount) {
    public PassageReport {
        new PassageQuality(percentile5, worstScore, start, duration, firstFrame, frameCount);
    }

    static PassageReport from(PassageQuality quality) {
        return new PassageReport(quality.percentile5(), quality.worstScore(), quality.start(), quality.duration(),
                quality.firstFrame(), quality.frameCount());
    }
}
