// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;
import io.github.cernunos.slimdeo.application.SleepPreference;

public final class LocalSleepPreference implements SleepPreference {
    private static final String FILE_NAME = "keep-awake.properties";
    private static final String ENABLED = "enabled";
    private static final int MAX_BYTES = 1_024;

    private final Path directory;

    public LocalSleepPreference(Optional<Path> stateDirectory) {
        directory = stateDirectory.orElseGet(LocalBatchStore::defaultDirectory);
    }

    @Override
    public boolean enabled() throws IOException {
        try (var files = LocalStateFiles.open(directory)) {
            return files.read(FILE_NAME, MAX_BYTES).map(properties -> properties.getProperty(ENABLED))
                    .filter("true"::equals).isPresent();
        } catch (LocalStateFiles.MalformedStateFile ignored) {
            return false;
        }
    }

    @Override
    public void save(boolean enabled) throws IOException {
        try (var files = LocalStateFiles.open(directory)) {
            if (enabled) {
                var properties = new Properties();
                properties.setProperty(ENABLED, "true");
                files.replace(FILE_NAME, properties, MAX_BYTES);
            } else {
                clear(files);
            }
        }
    }

    static void clear(LocalStateFiles files) throws IOException {
        files.delete(FILE_NAME);
    }
}
