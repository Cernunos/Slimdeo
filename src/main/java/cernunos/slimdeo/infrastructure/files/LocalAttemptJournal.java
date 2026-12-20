// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Pattern;
import cernunos.slimdeo.application.batch.BatchStoreException;
import cernunos.slimdeo.application.batch.BatchStoreException.Reason;
import cernunos.slimdeo.application.conversion.EncodingAttempt.Outcome;
import cernunos.slimdeo.application.history.AttemptHistory.Journal;
import cernunos.slimdeo.application.history.AttemptHistory.Observation;
import cernunos.slimdeo.application.history.AttemptHistory.ProofPolicy;
import cernunos.slimdeo.application.history.AttemptHistory.RecipeGroup;
import cernunos.slimdeo.application.history.AttemptHistory.VideoProfile;
import cernunos.slimdeo.application.history.StoredAttempt;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import static cernunos.slimdeo.infrastructure.files.BatchStateCodec.put;
import static cernunos.slimdeo.infrastructure.files.BatchStateCodec.putOptional;

/** Once written, an attempt stays separate from the queue row and its final decision. */
final class LocalAttemptJournal {
    private static final Pattern FILE_NAME = Pattern.compile(
            "attempt-[0-9]{19}-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.properties");
    private static final Pattern SOURCE_HASH = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern RECIPE_ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,95}");
    private static final int MAX_ATTEMPT_BYTES = 16 * 1024;
    private static final int MAX_HINT_ATTEMPTS = 512;
    private static final String HISTORICAL_VERSION = "1";
    private static final String HISTORY_VERSION = "2";
    private static final String EXPECTED_FRAMES = "expected_frames";
    private static final String CHROMA_FRAMES = "chroma_frames";
    private static final String MINIMUM_CB_PSNR = "chroma_minimum_cb_psnr";
    private static final String MINIMUM_CR_PSNR = "chroma_minimum_cr_psnr";
    // Keep the CSV contract independent of the additional machine-local properties.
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
    private ArrayDeque<Observation> recent;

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
        attempt.recipeId().ifPresent(recipe -> {
            put(data, "history_version", HISTORY_VERSION);
            put(data, "recipe_id", recipe);
            put(data, "lut_applied", stored.lutApplied());
            stored.sourceInfo().flatMap(VideoInfo::details).ifPresent(details -> writeProfile(data, details));
        });
        put(data, "scope", attempt.scope());
        put(data, "crf", attempt.crf());
        attempt.preset().ifPresent(value -> put(data, "preset", value));
        put(data, "elapsed_ms", attempt.elapsed().toMillis());
        put(data, "outcome", attempt.outcome());
        putOptional(data, "outcome_code", attempt.outcomeCode());
        putOptional(data, "vmaf_score", attempt.vmafScore());
        attempt.sourceBytes().ifPresent(value -> put(data, "measured_source_bytes", value));
        attempt.candidateBytes().ifPresent(value -> put(data, "candidate_bytes", value));
        attempt.expectedFrameCount().ifPresent(value -> put(data, EXPECTED_FRAMES, value));
        attempt.chroma().ifPresent(chroma -> {
            put(data, CHROMA_FRAMES, chroma.frameCount());
            put(data, MINIMUM_CB_PSNR, chroma.minimumCbPsnr());
            put(data, MINIMUM_CR_PSNR, chroma.minimumCrPsnr());
        });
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
        persist(name, data);
    }

    private void persist(String name, Properties data) throws IOException {
        files.replace(name, data, MAX_ATTEMPT_BYTES);
        if (recent != null) {
            readObservation(data).ifPresent(this::remember);
        }
    }

    private void remember(Observation observation) {
        if (recent.size() == MAX_HINT_ATTEMPTS) {
            recent.removeFirst();
        }
        recent.addLast(observation);
    }

    private static void writeProfile(Properties data, VideoInfo.Details details) {
        put(data, "source_profile", details.profile());
        put(data, "source_frame_rate", details.averageFrameRate()
                .map(rate -> rate.stripTrailingZeros().toPlainString()).orElse(""));
        put(data, "source_primaries", details.primaries());
        put(data, "source_transfer", details.transfer());
        put(data, "source_matrix", details.matrix());
        put(data, "source_range", details.range());
    }

    Journal readHistory() throws IOException {
        return readHistory(files.names(FILE_NAME.asMatchPredicate()));
    }

    List<Observation> recentObservations() throws IOException {
        if (recent == null) {
            var names = files.newestNames(FILE_NAME.asMatchPredicate(), MAX_HINT_ATTEMPTS);
            recent = new ArrayDeque<>(readHistory(names).observations());
        }
        return List.copyOf(recent);
    }

    private Journal readHistory(List<String> attempts) throws IOException {
        var observations = new ArrayList<Observation>();
        for (String name : attempts) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("Attempt history reading cancelled");
            }
            try {
                files.read(name, MAX_ATTEMPT_BYTES).flatMap(LocalAttemptJournal::readObservation)
                        .ifPresent(observations::add);
            } catch (LocalStateFiles.MalformedStateFile ignored) {
                // A damaged record remains available for diagnostics. The other records still count.
            }
        }
        return new Journal(observations, attempts.size() - observations.size());
    }

    private static Optional<Observation> readObservation(Properties data) {
        var policy = switch (data.getProperty("history_version", "")) {
            case HISTORICAL_VERSION -> ProofPolicy.HISTORICAL;
            case HISTORY_VERSION -> ProofPolicy.CHROMA_CHECKED;
            default -> null;
        };
        if (policy == null
                || !Coverage.FULL_FILE.name().equals(data.getProperty("scope"))
                || !Coverage.FULL_FILE.name().equals(data.getProperty("vmaf_coverage"))
                || !"false".equals(data.getProperty("lut_applied"))) {
            return Optional.empty();
        }
        try {
            BatchStateCodec.requireSchema(data);
            var outcome = Outcome.valueOf(required(data, "outcome"));
            if (outcome != Outcome.PASSED && outcome != Outcome.REJECTED) {
                return Optional.empty();
            }
            var observation = measuredObservation(data, policy);
            var target = QualityTarget.forPoints(integer(data, "target_vmaf"));
            var decision = policy.assess(target, observation.evidence());
            String recordedReason = data.getProperty("outcome_code", "");
            boolean consistent = decision == PublicationDecision.ELIGIBLE
                    ? outcome == Outcome.PASSED && recordedReason.isEmpty()
                    : outcome == Outcome.REJECTED && decision.name().equals(recordedReason);
            return consistent ? Optional.of(observation) : Optional.empty();
        } catch (IllegalArgumentException | DateTimeException | IOException malformed) {
            return Optional.empty();
        }
    }

    private static Observation measuredObservation(Properties data, ProofPolicy policy) {
        String identity = required(data, "source_sha256");
        String recipe = required(data, "recipe_id");
        int crf = integer(data, "crf");
        int preset = integer(data, "preset");
        if (!SOURCE_HASH.matcher(identity).matches() || !RECIPE_ID.matcher(recipe).matches()
                || crf < 0 || crf > 63 || preset < 0) {
            throw new IllegalArgumentException("Invalid attempt identity or encoder settings");
        }
        var profile = new VideoProfile(required(data, "source_codec"), integer(data, "source_width"),
                integer(data, "source_height"), required(data, "source_pixel_format"), value(data, "source_profile"),
                value(data, "source_frame_rate"), value(data, "source_primaries"), value(data, "source_transfer"),
                value(data, "source_matrix"), value(data, "source_range"));
        String model = required(data, "vmaf_model");
        String version = required(data, "vmaf_model_version");
        var group = new RecipeGroup(profile, recipe, crf, preset, required(data, "ffmpeg_version"),
                required(data, "ffprobe_version"), model, version, AudioMode.valueOf(required(data, "audio_mode")),
                policy);
        var quality = new VmafMeasurement(model, version, new BigDecimal(required(data, "vmaf_score")),
                Coverage.FULL_FILE, OptionalLong.of(longValue(data, "frames")));
        long source = longValue(data, "measured_source_bytes");
        if (profile.width() <= 0 || profile.height() <= 0 || source != longValue(data, "source_file_bytes")) {
            throw new IllegalArgumentException("The measured video differs from the source profile");
        }
        var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
        for (MediaCheck check : MediaCheck.values()) {
            String field = check.name().toLowerCase(Locale.ROOT);
            if (!check.requiredForProof() && !data.containsKey(field)) {
                continue;
            }
            var result = CheckResult.valueOf(required(data, field));
            if (result != CheckResult.PASSED) {
                throw new IllegalArgumentException("The attempt lacks verified media checks");
            }
            checks.put(check, result);
        }
        boolean strict = policy == ProofPolicy.CHROMA_CHECKED;
        var expectedFrames = strict && data.containsKey(EXPECTED_FRAMES)
                ? OptionalLong.of(longValue(data, EXPECTED_FRAMES)) : OptionalLong.empty();
        var chroma = strict ? readChroma(data) : Optional.<ChromaMeasurement>empty();
        if (strict && (expectedFrames.isEmpty() || !expectedFrames.equals(quality.frameCount())
                || chroma.filter(value -> value.frameCount() == expectedFrames.getAsLong()).isEmpty())) {
            throw new IllegalArgumentException("The attempt lacks a complete chroma and VMAF measurement");
        }
        var evidence = new PublicationEvidence(source, longValue(data, "candidate_bytes"), Optional.of(quality), checks,
                Optional.empty(), expectedFrames, chroma);
        return new Observation(identity, Instant.parse(required(data, "recorded_at")), group, evidence);
    }

    private static Optional<ChromaMeasurement> readChroma(Properties data) {
        if (data.containsKey(CHROMA_FRAMES) || data.containsKey(MINIMUM_CB_PSNR) || data.containsKey(MINIMUM_CR_PSNR)) {
            return Optional.of(new ChromaMeasurement(longValue(data, CHROMA_FRAMES),
                    new BigDecimal(required(data, MINIMUM_CB_PSNR)), new BigDecimal(required(data, MINIMUM_CR_PSNR))));
        }
        return Optional.empty();
    }

    private static String value(Properties data, String name) {
        String value = data.getProperty(name);
        if (value == null) {
            throw new IllegalArgumentException("Missing attempt field: " + name);
        }
        return value;
    }

    private static String required(Properties data, String name) {
        String value = value(data, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException("Empty attempt field: " + name);
        }
        return value;
    }

    private static int integer(Properties data, String name) {
        return Integer.parseInt(required(data, name));
    }

    private static long longValue(Properties data, String name) {
        return Long.parseLong(required(data, name));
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
        recent = null;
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
