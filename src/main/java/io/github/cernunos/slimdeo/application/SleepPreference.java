// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;

/** A desktop preference independent of the approved recipes and saved queue. */
public interface SleepPreference {
    boolean enabled() throws IOException;

    void save(boolean enabled) throws IOException;
}
