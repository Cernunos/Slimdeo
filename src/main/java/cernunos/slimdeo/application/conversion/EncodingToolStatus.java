// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.util.Optional;

/** Versions and capabilities of the media tools that Slimdeo will use. */
public record EncodingToolStatus(Optional<String> ffmpegVersion, Optional<String> ffprobeVersion,
                                 boolean svtAv1, boolean vmaf) {
    public boolean ffmpegAvailable() {
        return ffmpegVersion.isPresent();
    }
}
