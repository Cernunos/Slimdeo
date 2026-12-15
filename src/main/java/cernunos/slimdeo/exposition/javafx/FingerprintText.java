// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import cernunos.slimdeo.application.files.ReadProgress;

/** Formats an application read measurement without deriving new progress or speed estimates. */
final class FingerprintText {
    private FingerprintText() { }

    static String describe(Messages messages, ReadProgress read) {
        String key = switch (read.purpose()) {
            case SOURCE -> "batch.progress.fingerprint";
            case CANDIDATE -> "batch.progress.candidateFingerprint";
            case OUTPUT -> "batch.progress.outputFingerprint";
        };
        String label = messages.format(key, messages.fileSize(read.bytesRead()),
                messages.fileSize(read.expectedBytes()), messages.formatDuration(read.elapsed()));
        var speed = read.bytesPerSecond();
        return speed.isPresent() ? messages.format("batch.progress.readRate", label,
                messages.fileSize(speed.getAsDouble())) : label;
    }
}
