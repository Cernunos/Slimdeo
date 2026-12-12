// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.math.BigDecimal;
import java.util.Objects;

/** Lowest per-frame PSNR on each native chroma plane, in decibels. */
public record ChromaMeasurement(long frameCount, BigDecimal minimumCbPsnr, BigDecimal minimumCrPsnr) {
    public ChromaMeasurement {
        if (frameCount <= 0) {
            throw new IllegalArgumentException("The chroma measurement requires at least one frame");
        }
        requirePsnr(minimumCbPsnr);
        requirePsnr(minimumCrPsnr);
    }

    private static void requirePsnr(BigDecimal psnr) {
        Objects.requireNonNull(psnr, "chroma PSNR");
        if (psnr.scale() < -18 || psnr.scale() > 18
                || psnr.signum() < 0 || psnr.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("Chroma PSNR is outside the expected range");
        }
    }
}
