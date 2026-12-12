// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import io.github.cernunos.slimdeo.application.LanguagePreferences;

/** Stores the language with Slimdeo's other local data under the state-directory lock. */
public final class LocalLanguagePreferences implements LanguagePreferences {
    private static final String FILE_NAME = "language.properties";
    private static final String LANGUAGE = "language";
    private static final int MAX_BYTES = 1_024;

    private final Path directory;

    public LocalLanguagePreferences(Optional<Path> stateDirectory) {
        directory = stateDirectory.orElseGet(LocalBatchStore::defaultDirectory);
    }

    @Override
    public Optional<Locale> read() throws IOException {
        try (var files = LocalStateFiles.open(directory)) {
            return files.read(FILE_NAME, MAX_BYTES).map(properties -> properties.getProperty(LANGUAGE))
                    .map(Locale::forLanguageTag).filter(locale -> !locale.getLanguage().isEmpty());
        } catch (LocalStateFiles.MalformedStateFile ignored) {
            return Optional.empty();
        }
    }

    @Override
    public void save(Optional<Locale> language) throws IOException {
        try (var files = LocalStateFiles.open(directory)) {
            if (language.isEmpty()) {
                clear(files);
                return;
            }
            Locale locale = language.orElseThrow();
            if (locale.getLanguage().isEmpty()) {
                throw new IllegalArgumentException("Expected a display language");
            }
            var properties = new Properties();
            properties.setProperty(LANGUAGE, locale.toLanguageTag());
            files.replace(FILE_NAME, properties, MAX_BYTES);
        }
    }

    static void clear(LocalStateFiles files) throws IOException {
        files.delete(FILE_NAME);
    }
}
