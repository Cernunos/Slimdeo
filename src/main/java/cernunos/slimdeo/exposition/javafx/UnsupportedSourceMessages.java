// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import cernunos.slimdeo.application.conversion.UnsupportedSourceException;

final class UnsupportedSourceMessages {
    private UnsupportedSourceMessages() {
    }

    static String describe(Messages messages, UnsupportedSourceException refusal) {
        String reason = messages.text("unsupported." + refusal.reason().name());
        return refusal.detectedPixelFormat().map(pixels -> messages.format("unsupported.pixelFormatDetected", pixels))
                .or(() -> refusal.detectedTrack().map(track -> trackReason(messages, reason, track.tag())
                        + "\n" + messages.format("unsupported.trackDetected",
                        declared(messages, track.type()), declared(messages, track.codec()),
                        declared(messages, track.tag()))))
                .orElse(reason);
    }

    private static String trackReason(Messages messages, String reason, String tag) {
        return "mebx".equals(tag) ? messages.text("unsupported.quickTimeMebx") : reason;
    }

    private static String declared(Messages messages, String value) {
        return value.isEmpty() ? messages.text("report.notDeclared") : value;
    }
}
