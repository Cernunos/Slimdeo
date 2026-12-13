// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.ConversionFailure;

/** Streams a native report to disk so the application observes any write error. */
final class MediaReport {
    private MediaReport() {
    }

    static Optional<IOException> write(InputStream input, Path report) throws IOException {
        try (input; var output = Files.newOutputStream(report)) {
            byte[] buffer = new byte[8192];
            for (int size; (size = input.read(buffer)) != -1;) {
                try {
                    output.write(buffer, 0, size);
                } catch (IOException writeFailure) {
                    var failure = classify(report, writeFailure);
                    // Finish reading stdout so a native error remains visible in the exit status.
                    try {
                        input.transferTo(OutputStream.nullOutputStream());
                    } catch (IOException readFailure) {
                        failure.addSuppressed(readFailure);
                    }
                    return Optional.of(failure);
                }
            }
            return Optional.empty();
        }
    }

    private static IOException classify(Path report, IOException failure) {
        if (failure instanceof ClosedByInterruptException) {
            return failure;
        }
        try {
            if (Files.getFileStore(report).getUsableSpace() == 0) {
                return ConversionFailure.fullWorkspace(failure);
            }
        } catch (IOException | SecurityException unavailable) {
            failure.addSuppressed(unavailable);
        }
        return failure;
    }
}
