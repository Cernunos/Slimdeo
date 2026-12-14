// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.DetectedTrack;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.inspection.MediaDiagnostic;

public record StoredRow(Phase phase, Optional<Av1ConversionResult> result, Optional<String> sourceSha256,
                        Optional<String> outputSha256, Optional<String> issue, Optional<String> detectedPixelFormat,
                        Optional<DetectedTrack> detectedTrack, Optional<MediaDiagnostic> mediaDiagnostic) {
    private static final Pattern SHA_256 = Pattern.compile("[0-9a-f]{64}");
    static final String EXISTS = "DESTINATION_EXISTS";
    static final String OTHER = "CONVERSION_FAILED";
    private static final Set<String> GENERAL_ISSUES = Set.of(EXISTS, OTHER);

    public enum Phase { PENDING, RUNNING, PREPARED, PUBLISHED, REJECTED, CONFLICT, FAILED, INTERRUPTED, BLOCKED }

    public StoredRow(Phase phase, Optional<Av1ConversionResult> result, Optional<String> sourceSha256,
                     Optional<String> outputSha256, Optional<String> issue) {
        this(phase, result, sourceSha256, outputSha256, issue, Optional.empty(), Optional.empty());
    }

    public StoredRow(Phase phase, Optional<Av1ConversionResult> result, Optional<String> sourceSha256,
                     Optional<String> outputSha256, Optional<String> issue, Optional<String> detectedPixelFormat,
                     Optional<DetectedTrack> detectedTrack) {
        this(phase, result, sourceSha256, outputSha256, issue, detectedPixelFormat, detectedTrack, Optional.empty());
    }

    public StoredRow {
        Objects.requireNonNull(phase);
        Objects.requireNonNull(mediaDiagnostic);
        if (sourceSha256.filter(value -> !SHA_256.matcher(value).matches()).isPresent()
                || outputSha256.filter(value -> !SHA_256.matcher(value).matches()).isPresent()) {
            throw new IllegalArgumentException("Invalid stored fingerprint");
        }
        boolean verified = phase == Phase.PREPARED || phase == Phase.PUBLISHED;
        if (verified && (result.filter(StoredRow::admissible).isEmpty() || outputSha256.isEmpty())) {
            throw new IllegalArgumentException("A verified output requires a result and fingerprint");
        }
        if (!verified && (outputSha256.isPresent() || result.filter(Av1ConversionResult::published).isPresent())) {
            throw new IllegalArgumentException("Unexpected proof for an unpublished output");
        }
        if (issue.filter(code -> !knownIssue(code)).isPresent()) {
            throw new IllegalArgumentException("Invalid stored issue");
        }
        validateDiagnostic(issue.flatMap(UnsupportedSourceException::reasonForIssue).orElse(null),
                detectedPixelFormat, detectedTrack);
    }

    private static void validateDiagnostic(UnsupportedSourceException.Reason reason, Optional<String> detectedPixelFormat,
                                           Optional<DetectedTrack> detectedTrack) {
        if (detectedPixelFormat.isPresent() && (reason != UnsupportedSourceException.Reason.UNSUPPORTED_PIXEL_FORMAT
                || !UnsupportedSourceException.isPixelFormatName(detectedPixelFormat.orElseThrow()))) {
            throw new IllegalArgumentException("Invalid stored pixel format");
        }
        if (detectedTrack.isPresent() && reason != UnsupportedSourceException.Reason.ADDITIONAL_TRACK) {
            throw new IllegalArgumentException("Unexpected stored track diagnostic");
        }
    }

    static StoredRow in(Phase phase) {
        return new StoredRow(phase, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    StoredRow withoutOutcome(Phase next) {
        return new StoredRow(next, Optional.empty(), sourceSha256, Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), mediaDiagnostic);
    }

    StoredRow withMediaDiagnostic(Optional<MediaDiagnostic> diagnostic) {
        return new StoredRow(phase, result, sourceSha256, outputSha256, issue, detectedPixelFormat, detectedTrack, diagnostic);
    }

    boolean waiting() {
        return phase == Phase.PENDING || phase == Phase.INTERRUPTED;
    }

    public boolean resumable() {
        return switch (phase) {
            case PENDING, RUNNING, PREPARED, INTERRUPTED -> true;
            default -> false;
        };
    }

    private static boolean knownIssue(String code) {
        return GENERAL_ISSUES.contains(code) || UnsupportedSourceException.reasonForIssue(code).isPresent()
                || ConversionFailure.fromIssue(code).isPresent()
                || Arrays.stream(ConversionPreflightException.Reason.values())
                .anyMatch(reason -> reason.name().equals(code));
    }

    private static boolean admissible(Av1ConversionResult result) {
        return result.published() && result.candidateBytes() > 0 && result.candidateBytes() < result.sourceBytes()
                && result.vmafScore().filter(score -> score.compareTo(BigDecimal.valueOf(result.targetVmaf())) >= 0
                        && score.compareTo(BigDecimal.valueOf(100)) <= 0).isPresent();
    }
}
