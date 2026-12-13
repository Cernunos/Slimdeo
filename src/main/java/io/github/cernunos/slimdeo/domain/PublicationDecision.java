// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

/** Eligibility for publication. The actual publication is a separate operation. */
public enum PublicationDecision {
    ELIGIBLE,
    MISSING_VMAF_MEASUREMENT,
    PARTIAL_VMAF_MEASUREMENT,
    INCOMPLETE_MEDIA_CHECKS,
    UNREADABLE_CANDIDATE,
    DIMENSIONS_CHANGED,
    TIMELINE_CHANGED,
    COLOR_CHANGED,
    CHROMA_NOT_VERIFIED,
    CHROMA_BELOW_THRESHOLD,
    CAMERA_ARCHIVE_CHANGED,
    AUDIO_COPY_NOT_VERIFIED,
    TRACKS_CHANGED,
    BELOW_QUALITY_TARGET,
    NO_SIZE_GAIN
}
