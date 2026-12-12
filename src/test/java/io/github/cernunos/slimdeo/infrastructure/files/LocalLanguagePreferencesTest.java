// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalLanguagePreferencesTest {
    @TempDir
    Path directory;

    @Test
    void persistsARegionalLanguageAndCanFollowTheSystemAgain() throws IOException {
        var firstRun = new LocalLanguagePreferences(Optional.of(directory));
        assertTrue(firstRun.read().isEmpty());
        var simplifiedChinese = Optional.of(Locale.SIMPLIFIED_CHINESE);
        firstRun.save(simplifiedChinese);

        var nextRun = new LocalLanguagePreferences(Optional.of(directory));
        assertEquals(simplifiedChinese, nextRun.read());
        nextRun.save(Optional.empty());
        assertTrue(firstRun.read().isEmpty());
    }

    @Test
    void clearingLocalDataAlsoClearsTheLanguagePreference() throws IOException {
        var preferences = new LocalLanguagePreferences(Optional.of(directory));
        preferences.save(Optional.of(Locale.ITALIAN));
        try (var state = new LocalBatchStore(directory).open()) {
            state.purge();
        }
        assertTrue(preferences.read().isEmpty());
    }

    @Test
    void followsSystemWhenLanguageDataIsMalformedAndCanReplaceIt() throws IOException {
        Files.writeString(directory.resolve("language.properties"), "language=123");
        var preferences = new LocalLanguagePreferences(Optional.of(directory));
        assertTrue(preferences.read().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> preferences.save(Optional.of(Locale.ROOT)));
        preferences.save(Optional.of(Locale.GERMAN));
        assertEquals(Optional.of(Locale.GERMAN), preferences.read());
    }
}
