// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import io.github.cernunos.slimdeo.domain.Av1OutputNaming;

public record BatchRequest(List<Path> files, List<Folder> folders, Optional<Path> outputDirectory,
                           boolean preserveStructure, String suffix, Set<Path> excludedSources) {
    public static final String DEFAULT_SUFFIX = Av1OutputNaming.DEFAULT_SUFFIX;

    public BatchRequest {
        files = List.copyOf(files);
        folders = List.copyOf(folders);
        excludedSources = Set.copyOf(excludedSources);
    }

    public BatchRequest(List<Path> files, List<Folder> folders, Optional<Path> outputDirectory,
                        boolean preserveStructure, String suffix) {
        this(files, folders, outputDirectory, preserveStructure, suffix, Set.of());
    }

    public record Folder(Path directory, boolean recursive) {
    }
}
