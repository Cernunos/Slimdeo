// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import io.github.cernunos.slimdeo.application.ConversionPreflightException.Reason;
import io.github.cernunos.slimdeo.application.ConversionWorkspace.Staging;
import io.github.cernunos.slimdeo.domain.PublicationDecision;
import io.github.cernunos.slimdeo.domain.PublicationEvidence;
import io.github.cernunos.slimdeo.domain.PublicationPolicy;
import io.github.cernunos.slimdeo.domain.QualityTarget;
import io.github.cernunos.slimdeo.domain.VmafMeasurement;

/** Tunes an AV1 conversion and publishes it only after the full candidate passes verification. */
public final class ConvertAv1 {
    public enum Step { VALIDATING, SAMPLING, ENCODING, VERIFYING, PUBLISHING }

    private static final QualityTarget DEFAULT_TARGET = QualityTarget.VMAF_95;
    private static final List<Integer> CRF_SETTINGS = List.of(38, 32, 26, 20, 14);

    private final Av1Encoder encoder;
    private final Av1Verifier verifier;
    private final ConversionWorkspace workspace;
    private final EncodingToolsProbe tools;

    public ConvertAv1(Av1Encoder encoder, Av1Verifier verifier, ConversionWorkspace workspace, EncodingToolsProbe tools) {
        this.encoder = encoder;
        this.verifier = verifier;
        this.workspace = workspace;
        this.tools = tools;
    }

    public List<Integer> supportedTargets() {
        return Arrays.stream(QualityTarget.values()).map(QualityTarget::points).toList();
    }

    public Av1ConversionResult convert(Path source, Path destination, Consumer<Step> progress)
            throws IOException, InterruptedException {
        return convert(source, destination, DEFAULT_TARGET.points(), progress);
    }

    public Av1ConversionResult convert(Path source, Path destination, int targetVmaf, Consumer<Step> progress)
            throws IOException, InterruptedException {
        return convert(source, destination, targetVmaf, progress, true);
    }

    Av1ConversionResult convertAfterToolCheck(Path source, Path destination, int targetVmaf, Consumer<Step> progress)
            throws IOException, InterruptedException {
        return convert(source, destination, targetVmaf, progress, false);
    }

    private Av1ConversionResult convert(Path source, Path destination, int targetVmaf, Consumer<Step> progress,
                                        boolean checkTools) throws IOException, InterruptedException {
        QualityTarget target = QualityTarget.forPoints(targetVmaf);
        Path input = source.toAbsolutePath();
        Path output = destination.toAbsolutePath();
        if (output.getFileName() == null || !output.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mkv")) {
            throw new ConversionPreflightException(Reason.INVALID_DESTINATION);
        }

        report(progress, Step.VALIDATING);
        if (checkTools) {
            validateTools();
        }
        checkCancelled();
        Av1ConversionResult result = null;
        try (Staging staging = workspace.open(input, output)) {
            Duration duration = verifier.validateSource(input, staging.directory());
            report(progress, Step.SAMPLING);
            int firstSetting = chooseSetting(input, duration, staging.directory(), target);
            result = convertAndVerify(input, output, staging, firstSetting, target, progress);
        } catch (IOException failure) {
            // A cleanup error after a completed attempt does not undo an already published file.
            if (result != null) {
                return result.withCleanupWarning();
            }
            if (failure instanceof InterruptedIOException && Thread.interrupted()) {
                var cancellation = new InterruptedException("Conversion cancelled");
                cancellation.initCause(failure);
                throw cancellation;
            }
            throw failure;
        }
        return result;
    }

    void validateTools() throws ConversionPreflightException, InterruptedException {
        EncodingToolStatus status;
        try {
            status = tools.inspect();
        } catch (IOException failure) {
            throw new ConversionPreflightException(Reason.TOOL_CHECK_FAILED, failure);
        }
        if (!status.ffmpegAvailable()) {
            throw new ConversionPreflightException(Reason.FFMPEG_MISSING);
        }
        if (status.ffprobeVersion().isEmpty()) {
            throw new ConversionPreflightException(Reason.FFPROBE_MISSING);
        }
        if (!status.svtAv1()) {
            throw new ConversionPreflightException(Reason.SVT_AV1_MISSING);
        }
        if (!status.vmaf()) {
            throw new ConversionPreflightException(Reason.VMAF_MISSING);
        }
    }

    private int chooseSetting(Path source, Duration duration, Path directory, QualityTarget target)
            throws IOException, InterruptedException {
        for (int index = 0; index < CRF_SETTINGS.size(); index++) {
            checkCancelled();
            var sampleScore = encoder.sampleScore(source, duration, directory, CRF_SETTINGS.get(index));
            if (sampleScore.compareTo(target.minimumScore()) >= 0) {
                return index;
            }
        }
        return CRF_SETTINGS.size() - 1;
    }

    private Av1ConversionResult convertAndVerify(Path source, Path destination, Staging staging, int firstSetting,
                                                  QualityTarget target, Consumer<Step> progress)
            throws IOException, InterruptedException {
        int index = firstSetting;
        while (true) {
            int crf = CRF_SETTINGS.get(index);
            Path candidate = staging.directory().resolve("candidate-" + crf + ".mkv");
            report(progress, Step.ENCODING);
            encoder.encode(source, candidate, crf);
            report(progress, Step.VERIFYING);
            PublicationEvidence evidence = verifier.verify(source, candidate, staging.directory());
            PublicationDecision decision = PublicationPolicy.assess(target, evidence);

            if (decision == PublicationDecision.BELOW_QUALITY_TARGET && index + 1 < CRF_SETTINGS.size()) {
                staging.discard(candidate);
                index++;
                continue;
            }
            Optional<String> rejection = Optional.of(decision.name());
            if (decision == PublicationDecision.ELIGIBLE) {
                report(progress, Step.PUBLISHING);
                staging.checkSource();
                checkCancelled();
                staging.publish(candidate);
                rejection = Optional.empty();
            }
            return new Av1ConversionResult(destination, target.points(), crf,
                    evidence.measurement().map(VmafMeasurement::score), evidence.sourceBytes(), evidence.candidateBytes(),
                    rejection, false);
        }
    }

    private static void report(Consumer<Step> progress, Step step) throws InterruptedException {
        checkCancelled();
        progress.accept(step);
        checkCancelled();
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Conversion cancelled");
        }
    }
}
