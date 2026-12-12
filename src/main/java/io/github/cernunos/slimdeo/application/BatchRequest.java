// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import io.github.cernunos.slimdeo.domain.Av1OutputNaming;
import io.github.cernunos.slimdeo.domain.QualityTarget;

public record BatchRequest(List<Path> files, List<Folder> folders, Optional<Path> outputDirectory,
                           boolean preserveStructure, String suffix, Set<Path> excludedSources,
                           Optional<String> nameTemplate, int targetVmaf, Set<InputOccurrence> excludedOccurrences) {
    public static final String DEFAULT_SUFFIX = Av1OutputNaming.DEFAULT_SUFFIX;
    public static final List<String> NAME_TOKENS = Av1OutputNaming.NAME_TOKENS;

    public BatchRequest {
        files = List.copyOf(files);
        folders = List.copyOf(folders);
        excludedSources = Set.copyOf(excludedSources);
        excludedOccurrences = Set.copyOf(excludedOccurrences);
        Objects.requireNonNull(nameTemplate);
        QualityTarget.forPoints(targetVmaf);
    }

    public BatchRequest(List<Path> files, List<Folder> folders, Optional<Path> outputDirectory,
                        boolean preserveStructure, String suffix, Set<Path> excludedSources,
                        Optional<String> nameTemplate, int targetVmaf) {
        this(files, folders, outputDirectory, preserveStructure, suffix, excludedSources, nameTemplate, targetVmaf,
                Set.of());
    }

    public BatchRequest(List<Path> files, List<Folder> folders, Optional<Path> outputDirectory,
                        boolean preserveStructure, String suffix, Set<Path> excludedSources) {
        this(files, folders, outputDirectory, preserveStructure, suffix, excludedSources,
                Optional.empty(), QualityTarget.VMAF_95.points());
    }

    public BatchRequest(List<Path> files, List<Folder> folders, Optional<Path> outputDirectory,
                        boolean preserveStructure, String suffix) {
        this(files, folders, outputDirectory, preserveStructure, suffix, Set.of());
    }

    public record Folder(Path directory, boolean recursive) {
    }

    /** One appearance of an exact path in the ordered imports of a draft. */
    public record InputOccurrence(Path source, int ordinal) {
        public InputOccurrence {
            source = source.toAbsolutePath().normalize();
            if (ordinal < 1) {
                throw new IllegalArgumentException("The import occurrence must be positive");
            }
        }
    }
}
