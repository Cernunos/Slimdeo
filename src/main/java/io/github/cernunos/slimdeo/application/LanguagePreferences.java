// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.util.Locale;
import java.util.Optional;

/** An empty preference follows the system display language. */
public interface LanguagePreferences {
    Optional<Locale> read() throws IOException;

    void save(Optional<Locale> language) throws IOException;
}
