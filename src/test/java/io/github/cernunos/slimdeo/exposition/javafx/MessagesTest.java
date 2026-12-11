// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.util.Locale;
import org.junit.jupiter.api.Test;
import io.github.cernunos.slimdeo.application.VideoInspectionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MessagesTest {
    @Test
    void frenchUsesTheFrenchCatalog() {
        var messages = new Messages(Locale.FRENCH);

        assertEquals("Choisir une vidéo…", messages.text("action.chooseVideo"));
    }

    @Test
    void unsupportedLanguageUsesEnglish() {
        var messages = new Messages(Locale.forLanguageTag("qab"));

        assertEquals("Choose a video…", messages.text("action.chooseVideo"));
    }

    @Test
    void addingOneTranslationFileEnablesTheLanguageAndMissingKeysUseEnglish() {
        var messages = new Messages(Locale.forLanguageTag("qaa-BR"));

        assertEquals("Escolher um vídeo…", messages.text("action.chooseVideo"));
        assertEquals("Choose a video to inspect", messages.text("dialog.chooseVideo"));
    }

    @Test
    void formatsNumbersAndKeepsAFileNameAsData() {
        var messages = new Messages(Locale.ROOT);

        assertEquals("Size  12,345 bytes", messages.format("report.fileSize", 12345));
        assertEquals("Inspecting Amy’s {2026}.mkv…", messages.format("status.inspecting", "Amy’s {2026}.mkv"));
    }

    @Test
    void translatesEveryInspectionFailureAndKeepsTheToolDiagnostic() {
        var english = new Messages(Locale.ROOT);
        var french = new Messages(Locale.FRENCH);

        for (var reason : VideoInspectionException.Reason.values()) {
            var failure = new VideoInspectionException(reason);
            assertFalse(english.inspectionError(failure).isBlank(), reason.name());
            assertFalse(french.inspectionError(failure).isBlank(), reason.name());
        }

        var failure = new VideoInspectionException(VideoInspectionException.Reason.PROBE_REJECTED_INPUT,
                "Invalid data found when processing input");
        assertEquals("ffprobe n’a pas pu lire ce fichier.\n\nInvalid data found when processing input",
                french.inspectionError(failure));
    }
}
