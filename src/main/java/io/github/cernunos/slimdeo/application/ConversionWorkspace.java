// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.nio.file.Path;

public interface ConversionWorkspace {
    Staging open(Path source, Path destination) throws IOException, InterruptedException;

    interface Staging extends AutoCloseable {
        Path directory();

        void checkSource() throws IOException, InterruptedException;

        void publish(Path candidate) throws IOException;

        void discard(Path candidate) throws IOException;

        @Override
        void close() throws IOException;
    }
}
