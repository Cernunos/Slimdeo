// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import io.github.cernunos.slimdeo.domain.Av1OutputNaming;
import io.github.cernunos.slimdeo.domain.QualityTarget;

public record BatchRequest(List<Path> files, List<Folder> folders, Optional<Path> outputDirectory,
                           boolean preserveStructure, String suffix, Set<Path> excludedSources,
                           Optional<String> nameTemplate, int targetVmaf, Set<InputOccurrence> excludedOccurrences,
                           Map<Path, RowOptions> rowOptions) {
    public static final String DEFAULT_SUFFIX = Av1OutputNaming.DEFAULT_SUFFIX;
    public static final List<String> NAME_TOKENS = Av1OutputNaming.NAME_TOKENS;

    public BatchRequest {
        files = List.copyOf(files);
        folders = List.copyOf(folders);
        excludedSources = Set.copyOf(excludedSources);
        excludedOccurrences = Set.copyOf(excludedOccurrences);
        rowOptions = Map.copyOf(rowOptions);
        Objects.requireNonNull(nameTemplate);
        QualityTarget.forPoints(targetVmaf);
    }

    public BatchRequest(List<Path> files, List<Folder> folders, Optional<Path> outputDirectory,
                        boolean preserveStructure, String suffix, Set<Path> excludedSources,
                        Optional<String> nameTemplate, int targetVmaf, Set<InputOccurrence> excludedOccurrences) {
        this(files, folders, outputDirectory, preserveStructure, suffix, excludedSources, nameTemplate, targetVmaf,
                excludedOccurrences, Map.of());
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

    public static boolean validSuffix(String suffix) {
        return Av1OutputNaming.validSuffix(suffix);
    }

    /** Draft options for a source. The plan saves the resulting recipe and resolved destination. */
    public record RowOptions(BatchRecipe recipe, Optional<Path> outputDirectory, Optional<String> suffix) {
        public RowOptions {
            Objects.requireNonNull(recipe);
            outputDirectory = outputDirectory.map(path -> path.toAbsolutePath().normalize());
            Objects.requireNonNull(suffix);
        }

        public RowOptions(BatchRecipe recipe) {
            this(recipe, Optional.empty(), Optional.empty());
        }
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
