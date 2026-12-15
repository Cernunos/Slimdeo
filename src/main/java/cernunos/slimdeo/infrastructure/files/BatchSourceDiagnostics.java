// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;

/** Stores detailed diagnostics alongside the codes understood by older releases. */
final class BatchSourceDiagnostics {
    private static final String DOWNLOAD_REQUIRED = Problem.SOURCE_DOWNLOAD_REQUIRED.name();
    private static final String DOWNLOAD_DETAIL = ".sourceDownloadRequired";
    private static final String VIDEO_METADATA = "UNSUPPORTED_SOURCE_UNSUPPORTED_VIDEO_METADATA";
    private static final String VIDEO_METADATA_DETAIL = ".videoMetadataReason";
    private static final String COLOR_DECLARATION = "UNSUPPORTED_SOURCE_" + Reason.MP4_COLOR_DECLARATION.name();
    private static final String TRANSFER_CONFLICT = "UNSUPPORTED_SOURCE_" + Reason.MP4_TRANSFER_CONFLICT.name();
    private static final String TRANSFER_CONFLICT_DETAIL = ".mp4TransferConflict";
    private static final Set<Reason> SPECIFIC_VIDEO_METADATA_REASONS = Set.of(Reason.MP4_DISPLAY_PROFILE,
            Reason.MP4_DISPLAY_MATRIX, Reason.UNSUPPORTED_VIDEO_FRAME_METADATA, Reason.MP4_COLOR_DECLARATION,
            Reason.METT_SAMPLE_TIMELINE);

    private BatchSourceDiagnostics() { }

    static void writeProblem(Properties data, String key, Optional<Problem> problem) {
        writeSourceDiagnostic(data, key, problem.map(Problem::name), Problem.SOURCE_UNAVAILABLE.name());
    }

    static Optional<Problem> readProblem(Properties data, String key) {
        return readSourceDiagnostic(data, key, Problem.SOURCE_UNAVAILABLE.name()).map(Problem::valueOf);
    }

    static void writeIssue(Properties data, String key, Optional<String> value) {
        boolean transferConflict = value.filter(TRANSFER_CONFLICT::equals).isPresent();
        var detailed = transferConflict ? Optional.of(COLOR_DECLARATION)
                : value.filter(BatchSourceDiagnostics::isSpecificVideoMetadataIssue);
        if (detailed.isPresent()) {
            data.setProperty(key, VIDEO_METADATA);
            data.setProperty(key + VIDEO_METADATA_DETAIL, detailed.orElseThrow());
        } else {
            writeSourceDiagnostic(data, key, value, Problem.SOURCE_CHANGED.name());
        }
        if (transferConflict) {
            data.setProperty(key + TRANSFER_CONFLICT_DETAIL, "true");
        }
    }

    static Optional<String> readIssue(Properties data, String key) {
        var reason = readVideoMetadataIssue(data, key);
        String transferConflict = data.getProperty(key + TRANSFER_CONFLICT_DETAIL);
        if (transferConflict == null) {
            return reason;
        }
        if (!"true".equals(transferConflict) || reason.filter(COLOR_DECLARATION::equals).isEmpty()) {
            throw new IllegalArgumentException("Invalid MP4 transfer conflict diagnostic");
        }
        return Optional.of(TRANSFER_CONFLICT);
    }

    private static Optional<String> readVideoMetadataIssue(Properties data, String key) {
        var value = readSourceDiagnostic(data, key, Problem.SOURCE_CHANGED.name());
        String detailed = data.getProperty(key + VIDEO_METADATA_DETAIL);
        if (detailed == null) {
            return value;
        }
        if (value.filter(VIDEO_METADATA::equals).isEmpty() || !isSpecificVideoMetadataIssue(detailed)) {
            throw new IllegalArgumentException("Invalid video metadata diagnostic");
        }
        return Optional.of(detailed);
    }

    private static boolean isSpecificVideoMetadataIssue(String code) {
        return UnsupportedSourceException.reasonForIssue(code).filter(SPECIFIC_VIDEO_METADATA_REASONS::contains).isPresent();
    }

    private static void writeSourceDiagnostic(Properties data, String key, Optional<String> value, String legacyCode) {
        if (value.filter(DOWNLOAD_REQUIRED::equals).isPresent()) {
            data.setProperty(key, legacyCode);
            data.setProperty(key + DOWNLOAD_DETAIL, "true");
        } else {
            value.ifPresent(item -> data.setProperty(key, item));
        }
    }

    private static Optional<String> readSourceDiagnostic(Properties data, String key, String legacyCode) {
        var value = Optional.ofNullable(data.getProperty(key));
        String detail = data.getProperty(key + DOWNLOAD_DETAIL);
        if (detail == null) {
            return value;
        }
        if (!"true".equals(detail) || value.filter(legacyCode::equals).isEmpty()) {
            throw new IllegalArgumentException("Invalid source download diagnostic");
        }
        return Optional.of(DOWNLOAD_REQUIRED);
    }
}
