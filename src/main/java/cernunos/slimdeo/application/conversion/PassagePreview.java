// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;

/** Provides corresponding stills from the weakest measured passage. */
public interface PassagePreview {
    enum Position { START, MIDDLE, END }

    /**
     * The offset is measured from the first decoded video frame.
     * Each PNG is reduced to a display-sized image using the same presentation rules.
     */
    record Comparison(Duration offset, byte[] sourcePng, byte[] outputPng) {
        public Comparison {
            Objects.requireNonNull(offset);
            sourcePng = sourcePng.clone();
            outputPng = outputPng.clone();
        }

        @Override
        public byte[] sourcePng() {
            return sourcePng.clone();
        }

        @Override
        public byte[] outputPng() {
            return outputPng.clone();
        }
    }

    Comparison compare(Path source, Path output, PassageReport report, Position position)
            throws IOException, InterruptedException;
}
