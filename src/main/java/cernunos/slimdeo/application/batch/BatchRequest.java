// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import cernunos.slimdeo.domain.batch.Av1OutputNaming;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.QualityTarget;

public record BatchRequest(List<Path> files, List<Folder> folders, Optional<Path> outputDirectory,
                           boolean preserveStructure, String suffix, Set<Path> excludedSources,
                           Optional<String> nameTemplate, BatchRecipe defaultRecipe, Set<InputOccurrence> excludedOccurrences,
                           Map<Path, RowOptions> rowOptions, boolean contentSearch, Set<Path> excludedVerifiedOutputs) {
    public static final String DEFAULT_SUFFIX = Av1OutputNaming.DEFAULT_SUFFIX;
    public static final List<String> NAME_TOKENS = Av1OutputNaming.NAME_TOKENS;

    public BatchRequest {
        files = List.copyOf(files);
        folders = List.copyOf(folders);
        excludedSources = Set.copyOf(excludedSources);
        excludedOccurrences = Set.copyOf(excludedOccurrences);
        excludedVerifiedOutputs = Set.copyOf(excludedVerifiedOutputs);
        rowOptions = Map.copyOf(rowOptions);
        Objects.requireNonNull(nameTemplate);
        Objects.requireNonNull(defaultRecipe);
    }

    public BatchRequest(List<Path> files, List<Folder> folders, Optional<Path> outputDirectory,
                        boolean preserveStructure, String suffix, Set<Path> excludedSources,
                        Optional<String> nameTemplate, BatchRecipe defaultRecipe, Set<InputOccurrence> excludedOccurrences,
                        Map<Path, RowOptions> rowOptions, boolean contentSearch) {
        this(files, folders, outputDirectory, preserveStructure, suffix, excludedSources, nameTemplate,
                defaultRecipe, excludedOccurrences, rowOptions, contentSearch, Set.of());
    }

    public BatchRequest(List<Path> files, List<Folder> folders, Optional<Path> outputDirectory,
                        boolean preserveStructure, String suffix, Set<Path> excludedSources,
                        Optional<String> nameTemplate, BatchRecipe defaultRecipe, Set<InputOccurrence> excludedOccurrences,
                        Map<Path, RowOptions> rowOptions) {
        this(files, folders, outputDirectory, preserveStructure, suffix, excludedSources, nameTemplate,
                defaultRecipe, excludedOccurrences, rowOptions, false);
    }

    public BatchRequest withContentSearch(boolean enabled) {
        return new BatchRequest(files, folders, outputDirectory, preserveStructure, suffix, excludedSources,
                nameTemplate, defaultRecipe, excludedOccurrences, rowOptions, enabled, excludedVerifiedOutputs);
    }

    public BatchRequest withExcludedVerifiedOutputs(Set<Path> paths) {
        return new BatchRequest(files, folders, outputDirectory, preserveStructure, suffix, excludedSources,
                nameTemplate, defaultRecipe, excludedOccurrences, rowOptions, contentSearch, paths);
    }

    public BatchRequest(List<Path> files, List<Folder> folders, Optional<Path> outputDirectory,
                        boolean preserveStructure, String suffix, Set<Path> excludedSources,
                        Optional<String> nameTemplate, int targetVmaf, Set<InputOccurrence> excludedOccurrences,
                        Map<Path, RowOptions> rowOptions) {
        this(files, folders, outputDirectory, preserveStructure, suffix, excludedSources, nameTemplate,
                new BatchRecipe(targetVmaf, AudioMode.COPY, VideoTreatment.PRESERVE), excludedOccurrences, rowOptions);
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

    public static boolean validNameTemplate(String template) {
        return Av1OutputNaming.template(template).isPresent();
    }

    /** Draft options for a source. The plan saves the resulting recipe and resolved destination. */
    public record RowOptions(Optional<Integer> targetVmaf, Optional<AudioMode> audioMode,
                             Optional<VideoTreatment> videoTreatment, Optional<Path> outputDirectory,
                             Optional<String> suffix, Optional<String> nameTemplate) {
        public static final RowOptions INHERITED = new RowOptions(Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());

        public RowOptions {
            targetVmaf.ifPresent(QualityTarget::forPoints);
            Objects.requireNonNull(audioMode);
            Objects.requireNonNull(videoTreatment);
            outputDirectory = outputDirectory.map(path -> path.toAbsolutePath().normalize());
            Objects.requireNonNull(suffix);
            Objects.requireNonNull(nameTemplate);
            if (suffix.isPresent() && nameTemplate.isPresent()) {
                throw new IllegalArgumentException("Choose a suffix or a name template for the row");
            }
        }

        public RowOptions(Optional<Integer> targetVmaf, Optional<AudioMode> audioMode,
                          Optional<VideoTreatment> videoTreatment, Optional<Path> outputDirectory,
                          Optional<String> suffix) {
            this(targetVmaf, audioMode, videoTreatment, outputDirectory, suffix, Optional.empty());
        }

        public RowOptions(BatchRecipe recipe, Optional<Path> outputDirectory, Optional<String> suffix) {
            this(Optional.of(recipe.targetVmaf()), Optional.of(recipe.audioMode()),
                    Optional.of(recipe.videoTreatment()), outputDirectory, suffix, Optional.empty());
        }

        public RowOptions(BatchRecipe recipe) {
            this(recipe, Optional.empty(), Optional.empty());
        }

        public boolean isInherited() {
            return equals(INHERITED);
        }

        BatchRecipe resolveRecipe(BatchRecipe defaults) {
            return new BatchRecipe(targetVmaf.orElse(defaults.targetVmaf()), audioMode.orElse(defaults.audioMode()),
                    videoTreatment.orElse(defaults.videoTreatment()));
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
