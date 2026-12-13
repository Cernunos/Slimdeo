// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import cernunos.slimdeo.application.batch.BatchRequest.RowOptions;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

/** An edit of a draft selection. An untouched field keeps its current explicit value or its inheritance. */
public record RowOptionsEdit(FieldEdit<Integer> targetVmaf, FieldEdit<AudioMode> audioMode,
                             FieldEdit<VideoTreatment> videoTreatment, FieldEdit<Path> outputDirectory,
                             FieldEdit<String> suffix, FieldEdit<String> nameTemplate) {
    public RowOptionsEdit {
        Objects.requireNonNull(targetVmaf);
        Objects.requireNonNull(audioMode);
        Objects.requireNonNull(videoTreatment);
        Objects.requireNonNull(outputDirectory);
        Objects.requireNonNull(suffix);
        Objects.requireNonNull(nameTemplate);
        if (suffix.override().isPresent() && nameTemplate.override().isPresent()) {
            throw new IllegalArgumentException("Choose a suffix or a name template for the selection");
        }
    }

    public RowOptionsEdit(FieldEdit<Integer> targetVmaf, FieldEdit<AudioMode> audioMode,
                          FieldEdit<VideoTreatment> videoTreatment, FieldEdit<Path> outputDirectory,
                          FieldEdit<String> suffix) {
        this(targetVmaf, audioMode, videoTreatment, outputDirectory, suffix, FieldEdit.keep());
    }

    public boolean applyTo(Map<Path, RowOptions> draft, Collection<Path> selected) {
        boolean updated = false;
        for (Path source : selected) {
            var previous = draft.getOrDefault(source, RowOptions.INHERITED);
            var next = applyTo(previous);
            if (!previous.equals(next)) {
                if (next.isInherited()) {
                    draft.remove(source);
                } else {
                    draft.put(source, next);
                }
                updated = true;
            }
        }
        return updated;
    }

    public RowOptions applyTo(RowOptions previous) {
        Optional<String> resolvedSuffix = nameTemplate.override().isPresent()
                ? Optional.empty() : suffix.resolve(previous.suffix());
        Optional<String> resolvedTemplate = suffix.override().isPresent()
                ? Optional.empty() : nameTemplate.resolve(previous.nameTemplate());
        return new RowOptions(targetVmaf.resolve(previous.targetVmaf()), audioMode.resolve(previous.audioMode()),
                videoTreatment.resolve(previous.videoTreatment()), outputDirectory.resolve(previous.outputDirectory()),
                resolvedSuffix, resolvedTemplate);
    }

    public record FieldEdit<T>(boolean changed, Optional<T> override) {
        public FieldEdit {
            Objects.requireNonNull(override);
            if (!changed && override.isPresent()) {
                throw new IllegalArgumentException("An unchanged field has no replacement");
            }
        }

        public static <T> FieldEdit<T> keep() {
            return new FieldEdit<>(false, Optional.empty());
        }

        public static <T> FieldEdit<T> inherit() {
            return new FieldEdit<>(true, Optional.empty());
        }

        public static <T> FieldEdit<T> set(T value) {
            return new FieldEdit<>(true, Optional.of(value));
        }

        private Optional<T> resolve(Optional<T> previous) {
            return changed ? override : previous;
        }
    }
}
