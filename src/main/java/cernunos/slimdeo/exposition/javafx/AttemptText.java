// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;

final class AttemptText {
    private AttemptText() { }

    static String describe(Messages messages, String phase, Update update) {
        int attempt = update.attempt().orElseThrow();
        if (update.attemptDetails().isEmpty()) {
            return messages.format("batch.progress.attempt", phase, attempt);
        }
        var details = update.attemptDetails().orElseThrow();
        String label = messages.format("batch.progress.attemptBounded", phase, attempt, details.maximumAttempts());
        if (details.invocation().isPresent()) {
            var invocation = details.invocation().orElseThrow();
            String nativeName = invocation.encoder().nativeName();
            if (invocation.qualitySetting().isPresent()) {
                nativeName += " (" + invocation.encoder().settingName() + " " + invocation.qualitySetting().orElseThrow() + ")";
            }
            label = messages.format("batch.progress.fraction", label, nativeName);
        }
        return label;
    }
}
