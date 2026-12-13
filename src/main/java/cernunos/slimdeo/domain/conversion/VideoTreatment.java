// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.domain.conversion;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/** An approved choice for the rendered picture, fixed for the lifetime of a batch. */
public record VideoTreatment(Optional<Lut> lut) {
    public static final VideoTreatment PRESERVE = new VideoTreatment(Optional.empty());
    public static final int MAX_LUT_BYTES = 16 * 1024 * 1024;
    private static final Pattern SHA_256 = Pattern.compile("[0-9a-f]{64}");

    public VideoTreatment {
        Objects.requireNonNull(lut);
    }

    public record Lut(Path path, String sha256) {
        public Lut {
            Objects.requireNonNull(path);
            if (!path.isAbsolute() || !hasCubeExtension(path) || !SHA_256.matcher(sha256).matches()) {
                throw new IllegalArgumentException("Expected an absolute .cube path and a SHA-256 digest");
            }
            path = path.normalize();
        }
    }

    public static boolean hasCubeExtension(Path path) {
        return path.getFileName() != null && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".cube");
    }
}
