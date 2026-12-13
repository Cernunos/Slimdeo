// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.inspection;

import java.io.IOException;
import java.nio.file.Path;

/** Contrat de lecture des caractéristiques d’une vidéo locale. */
public interface VideoInspector {
    VideoInfo inspect(Path input) throws IOException, InterruptedException;
}
