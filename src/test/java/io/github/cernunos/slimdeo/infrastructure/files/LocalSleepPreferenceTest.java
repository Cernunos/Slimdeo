// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalSleepPreferenceTest {
    @TempDir
    Path directory;

    @Test
    void defaultsToOffPersistsConsentAndResetsWithLocalData() throws Exception {
        var preference = new LocalSleepPreference(Optional.of(directory));
        assertFalse(preference.enabled());
        preference.save(true);
        assertTrue(new LocalSleepPreference(Optional.of(directory)).enabled());
        preference.save(false);
        assertFalse(new LocalSleepPreference(Optional.of(directory)).enabled());

        preference.save(true);
        try (var store = new LocalBatchStore(directory).open()) {
            store.purge();
        }
        assertFalse(new LocalSleepPreference(Optional.of(directory)).enabled());
    }

    @Test
    void unrecognizedOrMalformedValuesLeaveTheOptionOff() throws Exception {
        var preference = new LocalSleepPreference(Optional.of(directory));
        var path = directory.resolve("keep-awake.properties");
        Files.writeString(path, "enabled=TRUE\n");
        assertFalse(preference.enabled());
        Files.writeString(path, "enabled=\\uTHIS\n");
        assertFalse(preference.enabled());
    }
}
