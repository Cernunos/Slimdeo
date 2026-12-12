// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.nio.file.Path;

/** Opens approved local paths with the applications registered on the desktop. */
public interface DesktopFiles {
    void openVideo(Path verifiedOutput) throws IOException;

    void openFolder(Path approvedFolder) throws IOException;
}
