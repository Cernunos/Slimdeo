// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import io.github.cernunos.slimdeo.application.BatchRequest.RowOptions;

/** An edit of a draft selection. An untouched field keeps its current explicit value or its inheritance. */
public record RowOptionsEdit(FieldEdit<Integer> targetVmaf, FieldEdit<AudioMode> audioMode,
                             FieldEdit<VideoTreatment> videoTreatment, FieldEdit<Path> outputDirectory,
                             FieldEdit<String> suffix) {
    public RowOptionsEdit {
        Objects.requireNonNull(targetVmaf);
        Objects.requireNonNull(audioMode);
        Objects.requireNonNull(videoTreatment);
        Objects.requireNonNull(outputDirectory);
        Objects.requireNonNull(suffix);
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
        return new RowOptions(targetVmaf.resolve(previous.targetVmaf()), audioMode.resolve(previous.audioMode()),
                videoTreatment.resolve(previous.videoTreatment()), outputDirectory.resolve(previous.outputDirectory()),
                suffix.resolve(previous.suffix()));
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
