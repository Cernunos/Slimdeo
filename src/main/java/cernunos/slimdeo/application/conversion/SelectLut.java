// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

/** Freezes the identity of a LUT selected for conversion. */
public final class SelectLut {
    private SelectLut() {
    }

    public static VideoTreatment fromFile(Path path, BatchFiles files) throws IOException, InterruptedException {
        Path selection = path.toAbsolutePath().normalize();
        if (!VideoTreatment.hasCubeExtension(selection)) {
            throw new UnsupportedSourceException(Reason.LUT_UNSUPPORTED, "Choose a 3D .cube LUT.");
        }
        var identity = files.sourceIdentity(selection).orElseThrow(() ->
                new UnsupportedSourceException(Reason.LUT_UNAVAILABLE, "The selected LUT cannot be read."));
        if (identity.sizeBytes() <= 0 || identity.sizeBytes() > VideoTreatment.MAX_LUT_BYTES
                || !VideoTreatment.hasCubeExtension(identity.canonicalPath())) {
            throw new UnsupportedSourceException(Reason.LUT_UNSUPPORTED, "The selected LUT is outside the supported limits.");
        }
        String digest = files.sha256(identity.canonicalPath());
        if (!files.sourceIdentity(selection).equals(Optional.of(identity))) {
            throw new UnsupportedSourceException(Reason.LUT_CHANGED, "The LUT changed while it was selected.");
        }
        return new VideoTreatment(Optional.of(new VideoTreatment.Lut(identity.canonicalPath(), digest)));
    }
}
