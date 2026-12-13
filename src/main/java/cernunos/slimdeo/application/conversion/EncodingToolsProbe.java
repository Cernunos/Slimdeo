// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;

/** Reads the capabilities of the installed encoding tool without processing media. */
public interface EncodingToolsProbe {
    EncodingToolStatus inspect() throws IOException, InterruptedException;
}
