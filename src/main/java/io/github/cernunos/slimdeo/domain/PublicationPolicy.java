// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.math.BigDecimal;
import java.util.Objects;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.CheckResult;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.MediaCheck;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;

/** Decides whether the verification evidence permits publishing an assembled candidate. */
public final class PublicationPolicy {
    public static final BigDecimal MINIMUM_CHROMA_PSNR = BigDecimal.valueOf(20);

    private PublicationPolicy() {
    }

    public static PublicationDecision assess(QualityTarget target, PublicationEvidence evidence) {
        return assess(target, evidence, true);
    }

    /** Reinterprets version 1 journal entries only, under their original publication policy. */
    public static PublicationDecision assessHistorical(QualityTarget target, PublicationEvidence evidence) {
        return assess(target, evidence, false);
    }

    private static PublicationDecision assess(QualityTarget target, PublicationEvidence evidence, boolean verifyChroma) {
        Objects.requireNonNull(target, "target");
        boolean incompleteChecks = false;
        for (var check : MediaCheck.values()) {
            if (!check.requiredForProof() && !evidence.mediaChecks().containsKey(check)) {
                continue;
            }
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

        if (verifyChroma && (evidence.expectedFrameCount().isEmpty()
                || !evidence.expectedFrameCount().equals(quality.frameCount()))) {
            return PublicationDecision.PARTIAL_VMAF_MEASUREMENT;
        }
        if (quality.score().compareTo(target.minimumScore()) < 0) {
            return PublicationDecision.BELOW_QUALITY_TARGET;
        }
        if (verifyChroma) {
            var measured = evidence.chroma();
            if (measured.isEmpty() || measured.orElseThrow().frameCount() != evidence.expectedFrameCount().orElseThrow()) {
                return PublicationDecision.CHROMA_NOT_VERIFIED;
            }
            ChromaMeasurement chroma = measured.orElseThrow();
            if (chroma.minimumCbPsnr().min(chroma.minimumCrPsnr()).compareTo(MINIMUM_CHROMA_PSNR) < 0) {
                return PublicationDecision.CHROMA_BELOW_THRESHOLD;
            }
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
            case CAMERA_ARCHIVE -> PublicationDecision.CAMERA_ARCHIVE_CHANGED;
            case AUDIO_COPY -> PublicationDecision.AUDIO_COPY_NOT_VERIFIED;
            case TRACKS -> PublicationDecision.TRACKS_CHANGED;
        };
    }
}
