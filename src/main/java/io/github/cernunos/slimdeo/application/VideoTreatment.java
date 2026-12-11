// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException.Reason;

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
            if (!path.isAbsolute() || !isCube(path) || !SHA_256.matcher(sha256).matches()) {
                throw new IllegalArgumentException("Expected an absolute .cube path and a SHA-256 digest");
            }
            path = path.normalize();
        }
    }

    public static VideoTreatment applyLut(Path path, BatchFiles files) throws IOException, InterruptedException {
        Path selection = path.toAbsolutePath().normalize();
        if (!isCube(selection)) {
            throw new UnsupportedSourceException(Reason.LUT_UNSUPPORTED, "Choose a 3D .cube LUT.");
        }
        var identity = files.sourceIdentity(selection).orElseThrow(() ->
                new UnsupportedSourceException(Reason.LUT_UNAVAILABLE, "The selected LUT cannot be read."));
        if (identity.sizeBytes() <= 0 || identity.sizeBytes() > MAX_LUT_BYTES || !isCube(identity.canonicalPath())) {
            throw new UnsupportedSourceException(Reason.LUT_UNSUPPORTED, "The selected LUT is outside the supported limits.");
        }
        String digest = files.sha256(identity.canonicalPath());
        if (!files.sourceIdentity(selection).equals(Optional.of(identity))) {
            throw new UnsupportedSourceException(Reason.LUT_CHANGED, "The LUT changed while it was selected.");
        }
        return new VideoTreatment(Optional.of(new Lut(identity.canonicalPath(), digest)));
    }

    void requirePreserve() throws UnsupportedSourceException {
        if (lut.isPresent()) {
            throw new UnsupportedSourceException(Reason.LUT_UNSUPPORTED, "This media adapter does not support applying a LUT.");
        }
    }

    private static boolean isCube(Path path) {
        return path.getFileName() != null && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".cube");
    }
}
