// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.LinkOption;
import java.nio.file.Path;

public final class LocalPaths {
    private LocalPaths() {
    }

    public static boolean resolvesDirectly(Path path, Path realPath) throws IOException {
        // Both lookups expand Windows short names. Only the followed lookup resolves directory links.
        return path.equals(realPath) || path.toRealPath(LinkOption.NOFOLLOW_LINKS).equals(realPath);
    }
}
