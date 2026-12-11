// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.util.Objects;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.CheckResult;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.MediaCheck;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;

/** Decides whether the verification evidence permits publishing an assembled candidate. */
public final class PublicationPolicy {
    private PublicationPolicy() {
    }

    public static PublicationDecision assess(QualityTarget target, PublicationEvidence evidence) {
        Objects.requireNonNull(target, "target");
        boolean incompleteChecks = false;
        for (var check : MediaCheck.values()) {
            switch (evidence.mediaChecks().getOrDefault(check, CheckResult.NOT_VERIFIED)) {
                case NOT_VERIFIED -> incompleteChecks = true;
                case FAILED -> {
                    return failedCheck(check);
                }
                case PASSED -> { }
            }
        }

        var measurement = evidence.measurement();
        if (measurement.isEmpty()) {
            return PublicationDecision.MISSING_VMAF_MEASUREMENT;
        }
        var quality = measurement.orElseThrow();
        if (quality.coverage() != Coverage.FULL_FILE) {
            return PublicationDecision.PARTIAL_VMAF_MEASUREMENT;
        }

        if (incompleteChecks) {
            return PublicationDecision.INCOMPLETE_MEDIA_CHECKS;
        }

        if (quality.score().compareTo(target.minimumScore()) < 0) {
            return PublicationDecision.BELOW_QUALITY_TARGET;
        }
        if (evidence.candidateBytes() >= evidence.sourceBytes()) {
            return PublicationDecision.NO_SIZE_GAIN;
        }
        return PublicationDecision.ELIGIBLE;
    }

    private static PublicationDecision failedCheck(MediaCheck check) {
        return switch (check) {
            case READABILITY -> PublicationDecision.UNREADABLE_CANDIDATE;
            case DIMENSIONS -> PublicationDecision.DIMENSIONS_CHANGED;
            case TIMELINE -> PublicationDecision.TIMELINE_CHANGED;
            case COLOR -> PublicationDecision.COLOR_CHANGED;
            case TRACKS -> PublicationDecision.TRACKS_CHANGED;
        };
    }
}
