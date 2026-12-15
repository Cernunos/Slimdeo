// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

/** Writes only anonymous observations from the experimental search. */
final class HistoryHintReceipt {
    private static final String PROPERTY = "slimdeo.benchmark.history.report";

    private HistoryHintReceipt() { }

    static boolean requested() {
        return System.getProperty(PROPERTY) != null;
    }

    static void append(HistoryHints.Decision decision, boolean used) throws IOException {
        Path receipt = Path.of(System.getProperty(PROPERTY));
        if (Files.notExists(receipt)) {
            Files.writeString(receipt, "id\treason\tgroups\tcrf\tused\telapsed_ms\n", StandardOpenOption.CREATE_NEW);
        }
        String crf = decision.crf().isPresent() ? Integer.toString(decision.crf().getAsInt()) : "";
        String row = String.format(Locale.ROOT, "%s\t%s\t%d\t%s\t%b\t%.6f\n", decision.id(), decision.reason(),
                decision.groups(), crf, used, decision.elapsedNanos() / 1e6);
        Files.writeString(receipt, row, StandardOpenOption.APPEND);
    }
}
