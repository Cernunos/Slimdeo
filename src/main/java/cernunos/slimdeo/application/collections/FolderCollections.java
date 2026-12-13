// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.collections;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/** Saves local collection definitions independently of the files they describe. */
public interface FolderCollections {
    List<FolderCollection> list() throws IOException;

    FolderCollection create(String name, List<Path> folders, boolean recursive, boolean contentSearch) throws IOException;

    FolderCollection rename(UUID id, String name) throws IOException;

    void remove(UUID id) throws IOException;
}
