// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.io.Serial;

public final class BatchStoreException extends IOException {
    @Serial
    private static final long serialVersionUID = 1L;

    public enum Reason { IN_USE, CORRUPT, WRITE_FAILED, UNFINISHED, CHANGED, NO_ATTEMPTS }

    private final Reason reason;

    public BatchStoreException(Reason reason) {
        this(reason, null);
    }

    public BatchStoreException(Reason reason, Throwable cause) {
        super(reason.name(), cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
