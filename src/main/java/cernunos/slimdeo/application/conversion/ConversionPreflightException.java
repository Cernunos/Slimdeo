// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.io.Serial;

/** A prerequisite that prevents the conversion from starting. */
public final class ConversionPreflightException extends IOException {
    @Serial
    private static final long serialVersionUID = 1L;

    public enum Reason {
        INVALID_DESTINATION,
        DESTINATION_UNAVAILABLE,
        PUBLICATION_UNSUPPORTED,
        INSUFFICIENT_SPACE,
        FFMPEG_MISSING,
        FFPROBE_MISSING,
        SVT_AV1_MISSING,
        VMAF_MISSING,
        TOOL_CHECK_FAILED,
        SOURCE_CHANGED,
        SOURCE_DOWNLOAD_REQUIRED,
        PREVIEW_FILES_CHANGED,
        PREVIEW_LUT_UNAVAILABLE
    }

    private final Reason reason;

    public ConversionPreflightException(Reason reason) {
        this(reason, null);
    }

    public ConversionPreflightException(Reason reason, Throwable cause) {
        super(reason.name(), cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
