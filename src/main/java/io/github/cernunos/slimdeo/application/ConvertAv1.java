// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;
import io.github.cernunos.slimdeo.application.ConversionPreflightException.Reason;
import io.github.cernunos.slimdeo.application.ConversionWorkspace.Staging;
import io.github.cernunos.slimdeo.application.EncodingAttempt.Outcome;
import io.github.cernunos.slimdeo.domain.PublicationDecision;
import io.github.cernunos.slimdeo.domain.PublicationEvidence;
import io.github.cernunos.slimdeo.domain.PublicationPolicy;
import io.github.cernunos.slimdeo.domain.QualityTarget;
import io.github.cernunos.slimdeo.domain.VmafMeasurement;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;

/** Tunes an AV1 conversion and publishes it only after the full candidate passes verification. */
public final class ConvertAv1 {
    public enum Step { VALIDATING, SAMPLING, ENCODING, VERIFYING, PUBLISHING }

    public interface Observer {
        default void sourceIdentified(Optional<String> sourceSha256) throws IOException {
        }

        default void attempted(EncodingAttempt attempt) throws IOException {
        }

        /** Records the verified candidate before the destination is created. */
        default void beforePublication(Staging staging, Path candidate, Av1ConversionResult verifiedResult)
                throws IOException, InterruptedException {
        }
    }

    private static final Observer NO_OBSERVER = new Observer() { };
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
        return convert(source, destination, targetVmaf, AudioMode.COPY, progress);
    }

    public Av1ConversionResult convert(Path source, Path destination, int targetVmaf, AudioMode audioMode,
                                        Consumer<Step> progress) throws IOException, InterruptedException {
        return convert(source, destination, targetVmaf, audioMode, progress, true, NO_OBSERVER);
    }

    Av1ConversionResult convertAfterToolCheck(Path source, Path destination, int targetVmaf, Consumer<Step> progress)
            throws IOException, InterruptedException {
        return convertAfterToolCheck(source, destination, targetVmaf, progress, NO_OBSERVER);
    }

    Av1ConversionResult convertAfterToolCheck(Path source, Path destination, int targetVmaf, Consumer<Step> progress,
                                             Observer observer) throws IOException, InterruptedException {
        return convertAfterToolCheck(source, destination, targetVmaf, AudioMode.COPY, progress, observer);
    }

    Av1ConversionResult convertAfterToolCheck(Path source, Path destination, int targetVmaf, AudioMode audioMode,
                                              Consumer<Step> progress, Observer observer)
            throws IOException, InterruptedException {
        return convert(source, destination, targetVmaf, audioMode, progress, false, observer);
    }

    private Av1ConversionResult convert(Path source, Path destination, int targetVmaf, AudioMode audioMode,
                                        Consumer<Step> progress, boolean checkTools, Observer observer)
            throws IOException, InterruptedException {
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
            observer.sourceIdentified(staging.sourceSha256());
            Duration duration = verifier.validateSource(input, staging.directory(), audioMode);
            report(progress, Step.SAMPLING);
            int firstSetting = chooseSetting(input, duration, staging.directory(), target, observer);
            result = convertAndVerify(input, output, staging, firstSetting, target, audioMode, progress, observer);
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

    EncodingToolStatus validateTools() throws ConversionPreflightException, InterruptedException {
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
        return status;
    }

    private int chooseSetting(Path source, Duration duration, Path directory, QualityTarget target, Observer observer)
            throws IOException, InterruptedException {
        for (int index = 0; index < CRF_SETTINGS.size(); index++) {
            checkCancelled();
            int crf = CRF_SETTINGS.get(index);
            long start = System.nanoTime();
            Av1Encoder.Sample sample;
            try {
                sample = encoder.sample(source, duration, directory, crf);
            } catch (IOException | InterruptedException failure) {
                observeFailure(observer, Coverage.EXCERPTS, crf, start, "SAMPLING_ERROR", failure);
                throw failure;
            }
            boolean passes = sample.score().compareTo(target.minimumScore()) >= 0;
            observer.attempted(new EncodingAttempt(Coverage.EXCERPTS, crf, encoder.preset(), elapsedSince(start),
                    passes ? Outcome.PASSED : Outcome.REJECTED,
                    passes ? Optional.empty() : Optional.of(PublicationDecision.BELOW_QUALITY_TARGET.name()),
                    Optional.of(sample.score()), sample.measurement(), OptionalLong.empty(), OptionalLong.empty(), Map.of()));
            if (passes) {
                return index;
            }
        }
        return CRF_SETTINGS.size() - 1;
    }

    private Av1ConversionResult convertAndVerify(Path source, Path destination, Staging staging, int firstSetting,
                                                  QualityTarget target, AudioMode audioMode, Consumer<Step> progress,
                                                  Observer observer)
            throws IOException, InterruptedException {
        int index = firstSetting;
        while (true) {
            int crf = CRF_SETTINGS.get(index);
            Path candidate = staging.directory().resolve("candidate-" + crf + ".mkv");
            report(progress, Step.ENCODING);
            long start = System.nanoTime();
            PublicationEvidence evidence = encodeAndVerify(source, candidate, staging.directory(), crf, audioMode,
                    progress, observer, start);
            PublicationDecision decision = PublicationPolicy.assess(target, evidence);
            var score = evidence.measurement().map(VmafMeasurement::score);
            var rejection = decision == PublicationDecision.ELIGIBLE
                    ? Optional.<String>empty() : Optional.of(decision.name());
            observer.attempted(new EncodingAttempt(Coverage.FULL_FILE, crf, encoder.preset(), elapsedSince(start),
                    rejection.isEmpty() ? Outcome.PASSED : Outcome.REJECTED, rejection, score, evidence.measurement(),
                    OptionalLong.of(evidence.sourceBytes()), OptionalLong.of(evidence.candidateBytes()),
                    evidence.mediaChecks()));

            if (decision == PublicationDecision.BELOW_QUALITY_TARGET && index + 1 < CRF_SETTINGS.size()) {
                staging.discard(candidate);
                index++;
                continue;
            }
            var result = new Av1ConversionResult(destination, target.points(), crf, score,
                    evidence.sourceBytes(), evidence.candidateBytes(), rejection, false,
                    evidence.measurement().flatMap(VmafMeasurement::passages).map(PassageReport::from),
                    evidence.outputAudioCodec());
            if (decision == PublicationDecision.ELIGIBLE) {
                report(progress, Step.PUBLISHING);
                observer.beforePublication(staging, candidate, result);
                staging.checkSource();
                checkCancelled();
                staging.publish(candidate);
            }
            return result;
        }
    }

    private PublicationEvidence encodeAndVerify(Path source, Path candidate, Path directory, int crf,
                                                 AudioMode audioMode, Consumer<Step> progress, Observer observer, long start)
            throws IOException, InterruptedException {
        try {
            encoder.encode(source, candidate, crf, audioMode);
        } catch (IOException | InterruptedException failure) {
            observeFailure(observer, Coverage.FULL_FILE, crf, start, "ENCODING_ERROR", failure);
            throw failure;
        }
        try {
            report(progress, Step.VERIFYING);
            return verifier.verify(source, candidate, directory, audioMode);
        } catch (IOException | InterruptedException failure) {
            observeFailure(observer, Coverage.FULL_FILE, crf, start, "VERIFICATION_ERROR", failure);
            throw failure;
        }
    }

    private void observeFailure(Observer observer, Coverage scope, int crf, long start, String failureCode,
                                Exception failure) throws IOException {
        // A pending interrupt can close file channels during journal writes.
        boolean interruptFlag = Thread.interrupted();
        try {
            boolean cancelled = interruptFlag || failure instanceof InterruptedException;
            var outcome = cancelled ? Outcome.INTERRUPTED : Outcome.FAILED;
            observer.attempted(new EncodingAttempt(scope, crf, encoder.preset(), elapsedSince(start), outcome,
                    Optional.of(cancelled ? "INTERRUPTED" : failureCode), Optional.empty(), Optional.empty(),
                    OptionalLong.empty(), OptionalLong.empty(), Map.of()));
        } catch (IOException journalFailure) {
            journalFailure.addSuppressed(failure);
            throw journalFailure;
        } finally {
            if (interruptFlag) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static Duration elapsedSince(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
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
