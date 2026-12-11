// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.io.Serial;

public final class UnsupportedSourceException extends IOException {
    @Serial
    private static final long serialVersionUID = 1L;

    public UnsupportedSourceException(String message) {
        super(message);
    }
}
