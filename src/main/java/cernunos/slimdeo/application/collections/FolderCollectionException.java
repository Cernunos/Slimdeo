// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.collections;

import java.io.IOException;
import java.io.Serial;

public final class FolderCollectionException extends IOException {
    @Serial
    private static final long serialVersionUID = 1L;

    public enum Reason { DUPLICATE_NAME, MISSING }

    private final Reason reason;

    public FolderCollectionException(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
