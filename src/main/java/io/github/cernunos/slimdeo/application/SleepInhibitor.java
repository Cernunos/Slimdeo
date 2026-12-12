// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.util.Optional;

/** Requests temporary protection against automatic system sleep. */
public interface SleepInhibitor {
    /** An empty result means the desktop or system could not accept the request. */
    Optional<Request> acquire(String reason) throws InterruptedException;

    interface Request extends AutoCloseable {
        /** Releases just this request. Calling this twice has the same effect as calling it once. */
        @Override
        void close();
    }
}
