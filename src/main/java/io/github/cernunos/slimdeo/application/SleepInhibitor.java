// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.util.Optional;

/** Requests temporary protection against automatic system sleep. */
public interface SleepInhibitor {
    /** An empty result means the desktop or system could not accept the request. */
    Optional<Request> acquire(String reason) throws InterruptedException;

    /**
     * Reports loss of an accepted request when the desktop provides that information.
     * The callback may run before this method returns or on a separate thread.
     */
    default Optional<Request> acquire(String reason, Runnable invalidated) throws InterruptedException {
        return acquire(reason);
    }

    interface Request extends AutoCloseable {
        /** Releases just this request. Calling this twice has the same effect as calling it once. */
        @Override
        void close();
    }
}
