// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.text.MessageFormat;
import java.util.Locale;
import java.util.ResourceBundle;
import io.github.cernunos.slimdeo.application.VideoInspectionException;

/** Loads one language and lets ResourceBundle resolve the English fallback. */
final class Messages {
    private final Locale locale;
    private final ResourceBundle bundle;

    Messages(Locale locale) {
        this.locale = locale;
        bundle = ResourceBundle.getBundle("i18n.messages", locale,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
    }

    String text(String key) {
        return bundle.getString(key);
    }

    String format(String key, Object... arguments) {
        return new MessageFormat(text(key), locale).format(arguments);
    }

    String inspectionError(Throwable error) {
        if (error instanceof VideoInspectionException failure) {
            String explanation = text("error." + failure.reason().name());
            return failure.diagnostic().isBlank() ? explanation : explanation + "\n\n" + failure.diagnostic();
        }
        return text("error.unexpected");
    }
}
