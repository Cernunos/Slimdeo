// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.CandidateFingerprint;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.Staging;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement;

/** Observes byte continuity around native verification and durable publication. */
record VerifiedCandidate(CandidateFingerprint fingerprint, PublicationEvidence evidence) {
    Av1ConversionResult assessment(Path destination, QualityTarget target, int crf, PublicationDecision decision,
                                   Av1Encoder.Recipe encoder, AudioMode audio, boolean lutApplied) {
        boolean eligible = decision == PublicationDecision.ELIGIBLE;
        var rejection = eligible ? Optional.<String>empty() : Optional.of(decision.name());
        var receipt = eligible ? PublicationReceipt.fromEligible(evidence, encoder, audio, lutApplied)
                : Optional.<PublicationReceipt>empty();
        var chroma = evidence.chroma()
                .filter(measured -> evidence.expectedFrameCount().orElse(0) == measured.frameCount())
                .map(ChromaReport::from);
        return new Av1ConversionResult(destination, target.points(), crf, evidence.measurement().map(VmafMeasurement::score),
                evidence.sourceBytes(), evidence.candidateBytes(), rejection, false,
                evidence.measurement().flatMap(VmafMeasurement::passages).map(PassageReport::from),
                evidence.outputAudioCodec(), List.of(), chroma, receipt);
    }

    void requireUnchanged(Staging staging, Consumer<ReadProgress> progress) throws IOException, InterruptedException {
        var current = staging.fingerprintCandidate(fingerprint.identity().canonicalPath(), progress);
        if (!fingerprint.equals(current)) {
            throw new IOException("The candidate changed after its initial fingerprint");
        }
    }
}
