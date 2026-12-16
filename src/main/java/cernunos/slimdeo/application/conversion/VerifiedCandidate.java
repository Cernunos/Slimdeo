// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.util.function.Consumer;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.CandidateFingerprint;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.Staging;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.domain.quality.PublicationEvidence;

/** Observes byte continuity around native verification and durable publication. */
record VerifiedCandidate(CandidateFingerprint fingerprint, PublicationEvidence evidence) {
    void requireUnchanged(Staging staging, Consumer<ReadProgress> progress) throws IOException, InterruptedException {
        var current = staging.fingerprintCandidate(fingerprint.identity().canonicalPath(), progress);
        if (!fingerprint.equals(current)) {
            throw new IOException("The candidate changed after its initial fingerprint");
        }
    }
}
