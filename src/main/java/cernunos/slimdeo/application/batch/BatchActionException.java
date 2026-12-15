// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.io.Serial;

/** A reason report actions can present without exposing platform exception text. */
public final class BatchActionException extends IOException {
    @Serial
    private static final long serialVersionUID = 1L;

    public enum Reason {
        OUTPUT_MISSING, OUTPUT_REPLACED, OUTPUT_UNAVAILABLE, FOLDER_UNAVAILABLE, DESKTOP_UNAVAILABLE,
        RETRY_INELIGIBLE, RETRY_SELECTION_CHANGED, SOURCE_UNAVAILABLE, SOURCE_DOWNLOAD_REQUIRED, SOURCE_CHANGED
    }

    private final Reason reason;

    public BatchActionException(Reason reason) {
        this(reason, null);
    }

    public BatchActionException(Reason reason, Throwable cause) {
        super(reason.name(), cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
