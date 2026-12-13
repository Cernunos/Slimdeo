// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application;

import java.util.Objects;
import cernunos.slimdeo.domain.QualityTarget;

/** Approved quality, audio and rendering choices for a conversion. */
public record BatchRecipe(int targetVmaf, AudioMode audioMode, VideoTreatment videoTreatment) {
    public BatchRecipe {
        QualityTarget.forPoints(targetVmaf);
        Objects.requireNonNull(audioMode);
        Objects.requireNonNull(videoTreatment);
    }
}
