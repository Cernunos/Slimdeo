// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.inspection;

import java.io.IOException;
import java.io.Serial;

/** An analysis failure that the interface can explain in the user's language. */
public final class VideoInspectionException extends IOException {
    @Serial
    private static final long serialVersionUID = 1L;

    public enum Reason {
        INPUT_UNAVAILABLE,
        SOURCE_DOWNLOAD_REQUIRED,
        PROBE_UNAVAILABLE,
        PROBE_TIMEOUT,
        PROBE_REJECTED_INPUT,
        REPORT_TOO_LARGE,
        INVALID_REPORT,
        NO_VIDEO_STREAM,
        INVALID_VIDEO_PROPERTIES
    }

    private final Reason reason;

    public VideoInspectionException(Reason reason) {
        this(reason, null);
    }

    public VideoInspectionException(Reason reason, Throwable cause) {
        super(reason.name(), cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
