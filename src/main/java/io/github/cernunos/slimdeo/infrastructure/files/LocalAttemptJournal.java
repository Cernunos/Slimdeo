// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import io.github.cernunos.slimdeo.application.AudioMode;
import java.util.regex.Pattern;
import io.github.cernunos.slimdeo.application.BatchStoreException;
import io.github.cernunos.slimdeo.application.BatchStoreException.Reason;
import io.github.cernunos.slimdeo.application.StoredAttempt;

import static io.github.cernunos.slimdeo.infrastructure.files.BatchStateCodec.put;
import static io.github.cernunos.slimdeo.infrastructure.files.BatchStateCodec.putOptional;

/** Once written, an attempt stays separate from the queue row and its final decision. */
final class LocalAttemptJournal {
    private static final Pattern FILE_NAME = Pattern.compile(
            "attempt-[0-9]{19}-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.properties");
    private static final int MAX_ATTEMPT_BYTES = 16 * 1024;
    private static final List<String> EXPORT_COLUMNS = List.of(
            "recorded_at", "batch_id", "row_index", "target_vmaf",
            "ffmpeg_version", "ffprobe_version", "svt_av1_available", "vmaf_available",
            "source_codec", "source_width", "source_height", "source_pixel_format", "source_duration",
            "source_file_bytes", "scope", "crf", "preset", "elapsed_ms", "outcome", "outcome_code",
            "vmaf_score", "vmaf_model", "vmaf_model_version", "vmaf_coverage", "frames",
            "measured_source_bytes", "candidate_bytes", "readability", "dimensions", "timeline", "color", "tracks",
            "audio_mode", "vmaf_p5", "weakest_window_score", "weakest_window_start", "weakest_window_duration",
            "weakest_window_first_frame", "weakest_window_frames");
    private static final List<String> REQUIRED_FIELDS = List.of(
            "recorded_at", "batch_id", "row_index", "target_vmaf", "scope", "crf", "elapsed_ms", "outcome");

    private final LocalStateFiles files;

    LocalAttemptJournal(LocalStateFiles files) {
        this.files = files;
    }

    void record(StoredAttempt stored) throws IOException {
        Properties data = BatchStateCodec.newDocument();
        put(data, "batch_id", stored.batchId());
        put(data, "row_index", stored.rowIndex());
        put(data, "recorded_at", stored.recordedAt());
        put(data, "target_vmaf", stored.targetVmaf());
        put(data, "audio_mode", stored.audioMode());
        putOptional(data, "source_sha256", stored.sourceSha256());
        putOptional(data, "ffmpeg_version", stored.tools().ffmpegVersion());
        putOptional(data, "ffprobe_version", stored.tools().ffprobeVersion());
        put(data, "svt_av1_available", stored.tools().svtAv1());
        put(data, "vmaf_available", stored.tools().vmaf());
        stored.sourceInfo().ifPresent(source -> {
            put(data, "source_codec", source.codec());
            put(data, "source_width", source.width());
            put(data, "source_height", source.height());
            put(data, "source_pixel_format", source.pixelFormat());
            putOptional(data, "source_duration", source.duration());
            put(data, "source_file_bytes", source.fileSizeBytes());
        });

        var attempt = stored.attempt();
        put(data, "scope", attempt.scope());
        put(data, "crf", attempt.crf());
        attempt.preset().ifPresent(value -> put(data, "preset", value));
        put(data, "elapsed_ms", attempt.elapsed().toMillis());
        put(data, "outcome", attempt.outcome());
        putOptional(data, "outcome_code", attempt.outcomeCode());
        putOptional(data, "vmaf_score", attempt.vmafScore());
        attempt.sourceBytes().ifPresent(value -> put(data, "measured_source_bytes", value));
        attempt.candidateBytes().ifPresent(value -> put(data, "candidate_bytes", value));
        attempt.mediaChecks().forEach((check, result) -> put(data, check.name().toLowerCase(Locale.ROOT), result));
        attempt.measurement().ifPresent(measured -> {
            put(data, "vmaf_model", measured.modelName());
            put(data, "vmaf_model_version", measured.modelVersion());
            put(data, "vmaf_coverage", measured.coverage());
            measured.frameCount().ifPresent(value -> put(data, "frames", value));
            measured.passages().ifPresent(passage -> {
                put(data, "vmaf_p5", passage.percentile5());
                put(data, "weakest_window_score", passage.worstScore());
                put(data, "weakest_window_start", passage.start());
                put(data, "weakest_window_duration", passage.duration());
                put(data, "weakest_window_first_frame", passage.firstFrame());
                put(data, "weakest_window_frames", passage.frameCount());
            });
        });

        String name = String.format(Locale.ROOT, "attempt-%019d-%s.properties",
                stored.recordedAt().toEpochMilli(), UUID.randomUUID());
        files.replace(name, data, MAX_ATTEMPT_BYTES);
    }

    void export(Path destination) throws IOException {
        List<String> attempts = files.names(FILE_NAME.asMatchPredicate());
        files.export(destination, writer -> {
            if (attempts.isEmpty()) {
                throw new BatchStoreException(BatchStoreException.Reason.NO_ATTEMPTS);
            }
            writeCsvRow(writer, EXPORT_COLUMNS);
            for (String attempt : attempts) {
                writeCsvRow(writer, readExportRow(attempt));
            }
        });
    }

    void purge() throws IOException {
        for (String file : files.names(FILE_NAME.asMatchPredicate())) {
            files.delete(file);
        }
    }

    private List<String> readExportRow(String name) throws BatchStoreException {
        try {
            Properties data = files.read(name, MAX_ATTEMPT_BYTES).orElseThrow(() -> new IOException("Missing attempt"));
            BatchStateCodec.requireSchema(data);
            if ("1".equals(data.getProperty("schema"))) {
                put(data, "audio_mode", AudioMode.COPY);
            }
            var row = new ArrayList<String>(EXPORT_COLUMNS.size());
            for (String required : REQUIRED_FIELDS) {
                if (data.getProperty(required, "").isBlank()) {
                    throw new IOException("Missing attempt field: " + required);
                }
            }
            for (String column : EXPORT_COLUMNS) {
                row.add(data.getProperty(column, ""));
            }
            return row;
        } catch (IOException failure) {
            throw new BatchStoreException(Reason.CORRUPT, failure);
        }
    }

    private static void writeCsvRow(BufferedWriter writer, List<String> fields) throws IOException {
        var escaped = fields.stream().map(LocalAttemptJournal::safeCell).toList();
        writer.write(String.join(",", escaped));
        writer.write("\r\n");
    }

    private static String safeCell(String raw) {
        String trimmed = raw.stripLeading();
        boolean formula = !trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0;
        boolean leadingControl = !raw.isEmpty() && Character.isISOControl(raw.charAt(0));
        String text = formula || leadingControl ? "'" + raw : raw;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
