// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.bootstrap;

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
        assertThrows(IllegalArgumentException.class,
                () -> DesktopOptions.parse(new String[] {"--qualify-target=97"}));
    }

    @Test
    void parsesTheRequestedQualificationTarget() {
        String[] args = {"--qualify-input=" + directory.resolve("input.mp4"),
            "--qualify-output=" + directory.resolve("output.mkv"),
            "--qualify-report=" + directory.resolve("result.txt"), "--qualify-target=97"};
        assertEquals(97, DesktopOptions.parse(args).qualification().orElseThrow().targetVmaf());
        args[3] = "--qualify-target=invalid";
        assertThrows(IllegalArgumentException.class, () -> DesktopOptions.parse(args));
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
