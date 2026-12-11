// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.bootstrap;

import java.nio.file.Path;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DesktopOptionsTest {
    @TempDir
    Path directory;

    @Test
    void acceptsAnExplicitLanguageAndAnIsolatedPortableStateDirectory() {
        Path state = directory.resolve("État portable");
        var options = DesktopOptions.parse(new String[] {"--language=fr", "--state-dir=" + state});

        assertEquals(Locale.FRENCH, options.locale());
        assertEquals(state, options.stateDirectory().orElseThrow());
        assertFalse(options.qualification().isPresent());
    }

    @Test
    void keepsAbsoluteQualificationPathsWithSpacesAndAccents() {
        Path input = directory.resolve("entrée caméra.mkv");
        Path output = directory.resolve("sortie AV1.mkv");
        Path report = directory.resolve("recette du paquet.txt");
        var options = DesktopOptions.parse(new String[] {
                "--qualify-input=" + input, "--qualify-output=" + output, "--qualify-report=" + report
        });

        assertEquals(new DesktopOptions.Conversion(input, output, report), options.qualification().orElseThrow());
    }

    @Test
    void rejectsRelativePathsAndIncompleteCommands() {
        assertThrows(IllegalArgumentException.class,
                () -> DesktopOptions.parse(new String[] {"--state-dir=relative"}));
        assertThrows(IllegalArgumentException.class,
                () -> DesktopOptions.parse(new String[] {"--qualify-input=" + directory.resolve("input.mkv")}));
    }

    @Test
    void keepsWindowVerificationAndLocalPurgeAsSeparateCommands() {
        Path report = directory.resolve("rapport.txt");
        assertThrows(IllegalArgumentException.class, () -> DesktopOptions.parse(new String[] {
                "--smoke-window=" + report, "--purge-local-data=" + report
        }));
        assertThrows(IllegalArgumentException.class,
                () -> DesktopOptions.parse(new String[] {"--language=en", "--language=fr"}));
    }
}
