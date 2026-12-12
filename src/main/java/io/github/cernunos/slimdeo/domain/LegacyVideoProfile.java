// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.domain;

import java.util.Optional;

/** Initial archive profiles with a qualified path to AV1. Full verification still applies. */
public enum LegacyVideoProfile {
    AVI_MPEG4("mpeg4"),
    ASF_WMV2("wmv2");

    private final String videoCodec;

    LegacyVideoProfile(String videoCodec) {
        this.videoCodec = videoCodec;
    }

    public static Optional<LegacyVideoProfile> forContainer(String container) {
        return switch (container) {
            case "avi" -> Optional.of(AVI_MPEG4);
            case "asf" -> Optional.of(ASF_WMV2);
            default -> Optional.empty();
        };
    }

    public boolean matches(String detectedVideoCodec, String pixels, Optional<String> audioCodec) {
        return videoCodec.equals(detectedVideoCodec) && "yuv420p".equals(pixels)
                && audioCodec.filter(codec -> !supportsAudio(codec)).isEmpty();
    }

    private boolean supportsAudio(String codec) {
        return "pcm_s16le".equals(codec) || (this == ASF_WMV2 && "wmav2".equals(codec));
    }
}
