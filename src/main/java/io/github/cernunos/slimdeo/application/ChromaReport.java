// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.math.BigDecimal;
import java.util.Objects;
import io.github.cernunos.slimdeo.domain.ChromaMeasurement;
import io.github.cernunos.slimdeo.domain.PublicationPolicy;

/** Evidence from the whole-video chroma check, with the floor applied at the time. */
public record ChromaReport(long frameCount, BigDecimal minimumCbPsnr, BigDecimal minimumCrPsnr,
                           BigDecimal minimumRequiredPsnr) {
    public ChromaReport {
        new ChromaMeasurement(frameCount, minimumCbPsnr, minimumCrPsnr);
        Objects.requireNonNull(minimumRequiredPsnr, "minimumRequiredPsnr");
        if (minimumRequiredPsnr.scale() < -18 || minimumRequiredPsnr.scale() > 18
                || minimumRequiredPsnr.signum() <= 0 || minimumRequiredPsnr.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("The chroma PSNR floor is outside the expected range");
        }
    }

    static ChromaReport from(ChromaMeasurement chroma) {
        return new ChromaReport(chroma.frameCount(), chroma.minimumCbPsnr(), chroma.minimumCrPsnr(),
                PublicationPolicy.MINIMUM_CHROMA_PSNR);
    }

    public boolean meetsMinimum() {
        return minimumCbPsnr.min(minimumCrPsnr).compareTo(minimumRequiredPsnr) >= 0;
    }
}
