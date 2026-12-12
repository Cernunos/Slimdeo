// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.util.Objects;
import io.github.cernunos.slimdeo.domain.QualityTarget;

/** Approved quality, audio and rendering choices for a conversion. */
public record BatchRecipe(int targetVmaf, AudioMode audioMode, VideoTreatment videoTreatment) {
    public BatchRecipe {
        QualityTarget.forPoints(targetVmaf);
        Objects.requireNonNull(audioMode);
        Objects.requireNonNull(videoTreatment);
    }
}
