// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import cernunos.slimdeo.application.batch.StoredBatch;
import cernunos.slimdeo.application.batch.StoredRow;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ChromaReport;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.DetectedTrack;
import cernunos.slimdeo.application.conversion.PassageReport;
import cernunos.slimdeo.application.conversion.StageCost;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.batch.FileIdentity;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

/** Explicit, versioned encoding of the approved paths and their durable states. */
final class BatchStateCodec {
    static final int MAX_ROWS = 50_000;
    // Older plans at the 64 MiB limit acquire explicit row identities and order when saved again.
    static final int MAX_SNAPSHOT_BYTES = 72 * 1024 * 1024;
    static final int MAX_ROW_BYTES = 64 * 1024;
    private static final String VERIFIED_SELECTION = "6";
    private static final String CONFIGURED_ROWS = "5";
    private static final String IDENTIFIED_ROWS = "4";
    private static final String LUT_SNAPSHOT = "3";
    private static final String APPLY_LUT = "batch.applyLut";
    private static final String LUT_PATH = "batch.lut.path";
    private static final String LUT_SHA256 = "batch.lut.sha256";
    private static final String EXECUTION_ORDER = "batch.executionOrder";
    private static final String DOWNLOAD_REQUIRED = Problem.SOURCE_DOWNLOAD_REQUIRED.name();
    private static final String DOWNLOAD_DETAIL = ".sourceDownloadRequired";

    private BatchStateCodec() {
    }

    record Snapshot(UUID generation, StoredBatch batch) {
    }

    static Properties encodeSnapshot(Snapshot snapshot) throws IOException {
        var batch = snapshot.batch();
        if (batch.plan().entries().size() > MAX_ROWS) {
            throw new IOException("The batch exceeds the supported number of rows");
        }
        Properties data = newDocument();
        boolean reordered = !batch.executionOrder().equals(StoredBatch.defaultExecutionOrder(batch.plan()));
        boolean customized = batch.plan().entries().stream().anyMatch(entry -> entry.recipeOverride().isPresent());
        boolean verifiedSelection = batch.plan().entries().stream()
                .anyMatch(entry -> entry.problem().filter(Problem.VERIFIED_OUTPUT_EXCLUDED::equals).isPresent());
        String schema = reordered || customized ? CONFIGURED_ROWS : IDENTIFIED_ROWS;
        put(data, "schema", verifiedSelection ? VERIFIED_SELECTION : schema);
        put(data, "batch.id", batch.id());
        put(data, "batch.generation", snapshot.generation());
        put(data, "batch.target", batch.targetVmaf());
        put(data, "batch.audio", batch.audioMode());
        put(data, APPLY_LUT, batch.videoTreatment().lut().isPresent());
        putOptional(data, "batch.retryOf", batch.retryOf());
        batch.videoTreatment().lut().ifPresent(lut -> {
            put(data, LUT_PATH, lut.path());
            put(data, LUT_SHA256, lut.sha256());
        });
        put(data, "batch.rows", batch.rows().size());
        if (reordered) {
            put(data, EXECUTION_ORDER,
                    batch.executionOrder().stream().map(String::valueOf).collect(Collectors.joining(",")));
        }
        for (int index = 0; index < batch.rows().size(); index++) {
            put(data, index + ".entry.id", batch.rowIds().get(index));
            writeEntry(data, index + ".entry.", batch.plan().entries().get(index));
            writeRow(data, index + ".row.", batch.rows().get(index));
        }
        return data;
    }

    static Snapshot decodeSnapshot(Properties data) throws IOException {
        String schema = data.getProperty("schema");
        boolean verifiedSelection = VERIFIED_SELECTION.equals(schema);
        boolean configuredRows = CONFIGURED_ROWS.equals(schema) || verifiedSelection;
        boolean identifiedRows = IDENTIFIED_ROWS.equals(schema) || configuredRows;
        boolean legacyLut = LUT_SNAPSHOT.equals(schema);
        if (!identifiedRows && !legacyLut) {
            requireSchema(data);
        }
        try {
            UUID id = UUID.fromString(required(data, "batch.id"));
            UUID generation = UUID.fromString(required(data, "batch.generation"));
            int target = integer(data, "batch.target");
            AudioMode audio = "1".equals(schema)
                    ? AudioMode.COPY : AudioMode.valueOf(required(data, "batch.audio"));
            VideoTreatment treatment = readTreatment(data, identifiedRows ? booleanValue(data, APPLY_LUT) : legacyLut);
            int count = integer(data, "batch.rows");
            if (count < 0 || count > MAX_ROWS) {
                throw new IllegalArgumentException("Invalid row count");
            }
            var entries = new ArrayList<Entry>(count);
            var rows = new ArrayList<StoredRow>(count);
            var rowIds = identifiedRows ? new ArrayList<UUID>(count) : StoredBatch.legacyRowIds(id, count);
            for (int index = 0; index < count; index++) {
                Entry entry = readEntry(data, index + ".entry.", configuredRows);
                if (!verifiedSelection && entry.problem().filter(Problem.VERIFIED_OUTPUT_EXCLUDED::equals).isPresent()) {
                    throw new IllegalArgumentException("The snapshot does not declare verified exclusions");
                }
                entries.add(entry);
                rows.add(readRow(data, index + ".row."));
                if (identifiedRows) {
                    rowIds.add(UUID.fromString(required(data, index + ".entry.id")));
                }
            }
            var retryOf = identifiedRows ? optional(data, "batch.retryOf", UUID::fromString) : Optional.<UUID>empty();
            var plan = new BatchPlan(entries);
            if (!configuredRows && data.containsKey(EXECUTION_ORDER)) {
                throw new IllegalArgumentException("The snapshot does not declare a conversion order");
            }
            var order = optional(data, EXECUTION_ORDER, BatchStateCodec::readExecutionOrder)
                    .orElseGet(() -> StoredBatch.defaultExecutionOrder(plan));
            return new Snapshot(generation, new StoredBatch(id, target, plan, rows, audio,
                    treatment, rowIds, retryOf, order));
        } catch (IllegalArgumentException | DateTimeException malformed) {
            throw new IOException("Invalid batch snapshot", malformed);
        }
    }

    private static List<Integer> readExecutionOrder(String value) {
        // A ready index has at most five digits. Bound the text before allocating individual entries.
        if (value.length() > MAX_ROWS * 6) {
            throw new IllegalArgumentException("Invalid execution order size");
        }
        return Arrays.stream(value.split(",", -1)).map(Integer::parseInt).toList();
    }

    private static VideoTreatment readTreatment(Properties data, boolean usesLut) {
        if (usesLut) {
            var lut = new VideoTreatment.Lut(approvedPath(required(data, LUT_PATH)), required(data, LUT_SHA256));
            return new VideoTreatment(Optional.of(lut));
        }
        if (data.containsKey(LUT_PATH) || data.containsKey(LUT_SHA256)) {
            throw new IllegalArgumentException("The snapshot format does not declare a LUT");
        }
        return VideoTreatment.PRESERVE;
    }

    static Properties encodeRow(UUID id, int index, UUID rowId, StoredRow row) {
        Properties data = newDocument();
        put(data, "schema", IDENTIFIED_ROWS);
        put(data, "batch.id", id);
        put(data, "row.index", index);
        put(data, "row.id", rowId);
        writeRow(data, "row.", row);
        return data;
    }

    static StoredRow decodeRow(Properties data, UUID id, int index, UUID rowId) throws IOException {
        boolean identifiedRow = IDENTIFIED_ROWS.equals(data.getProperty("schema"));
        if (!identifiedRow) {
            requireSchema(data);
        }
        try {
            if (!id.equals(UUID.fromString(required(data, "batch.id"))) || index != integer(data, "row.index")) {
                throw new IllegalArgumentException("The state does not belong to this row");
            }
            if ((identifiedRow || data.containsKey("row.id"))
                    && !rowId.equals(UUID.fromString(required(data, "row.id")))) {
                throw new IllegalArgumentException("The state does not match the row's identity");
            }
            return readRow(data, "row.");
        } catch (IllegalArgumentException | DateTimeException malformed) {
            throw new IOException("Invalid batch row", malformed);
        }
    }

    private static void writeEntry(Properties data, String prefix, Entry entry) {
        put(data, prefix + "source", entry.source());
        putOptional(data, prefix + "outputRoot", entry.outputRoot());
        putOptional(data, prefix + "destination", entry.destination());
        writeSourceDiagnostic(data, prefix + "problem", entry.problem().map(Problem::name), Problem.SOURCE_UNAVAILABLE.name());
        entry.sourceIdentity().ifPresent(source -> {
            put(data, prefix + "identity.path", source.canonicalPath());
            putOptional(data, prefix + "identity.key", source.fileKey());
            put(data, prefix + "identity.bytes", source.sizeBytes());
            put(data, prefix + "identity.modified", source.lastModifiedAt());
            put(data, prefix + "identity.created", source.createdAt());
        });
        entry.recipeOverride().ifPresent(recipe -> writeRecipe(data, prefix + "recipe.", recipe));
    }

    private static Entry readEntry(Properties data, String prefix, boolean scheduledRows) {
        var identity = optional(data, prefix + "identity.path", BatchStateCodec::approvedPath)
                .map(path -> new FileIdentity(path, optional(data, prefix + "identity.key", Function.identity()),
                        longValue(data, prefix + "identity.bytes"), Instant.parse(required(data, prefix + "identity.modified")),
                        Instant.parse(required(data, prefix + "identity.created"))));
        var root = optional(data, prefix + "outputRoot", BatchStateCodec::approvedPath);
        var destination = optional(data, prefix + "destination", BatchStateCodec::approvedPath);
        if (destination.isPresent()) {
            Path output = destination.orElseThrow();
            if (root.filter(path -> !path.equals(output) && output.startsWith(path)).isEmpty()) {
                throw new IllegalArgumentException("The saved destination is outside its approved root");
            }
        }
        return new Entry(approvedPath(required(data, prefix + "source")), identity, root, destination,
                readSourceDiagnostic(data, prefix + "problem", Problem.SOURCE_UNAVAILABLE.name()).map(Problem::valueOf),
                readRecipe(data, prefix + "recipe.", scheduledRows));
    }

    private static void writeRecipe(Properties data, String prefix, BatchRecipe recipe) {
        put(data, prefix + "target", recipe.targetVmaf());
        put(data, prefix + "audio", recipe.audioMode());
        recipe.videoTreatment().lut().ifPresent(lut -> {
            put(data, prefix + "lut.path", lut.path());
            put(data, prefix + "lut.sha256", lut.sha256());
        });
    }

    private static Optional<BatchRecipe> readRecipe(Properties data, String prefix, boolean scheduledRows) {
        boolean hasLut = data.containsKey(prefix + "lut.path") || data.containsKey(prefix + "lut.sha256");
        if (!(hasLut || data.containsKey(prefix + "target") || data.containsKey(prefix + "audio"))) {
            return Optional.empty();
        }
        if (!scheduledRows) {
            throw new IllegalArgumentException("The snapshot format does not declare row recipes");
        }
        var treatment = hasLut
                ? new VideoTreatment(Optional.of(new VideoTreatment.Lut(
                    approvedPath(required(data, prefix + "lut.path")), required(data, prefix + "lut.sha256"))))
                : VideoTreatment.PRESERVE;
        return Optional.of(new BatchRecipe(integer(data, prefix + "target"),
                AudioMode.valueOf(required(data, prefix + "audio")), treatment));
    }

    private static void writeRow(Properties data, String prefix, StoredRow row) {
        put(data, prefix + "phase", row.phase());
        putOptional(data, prefix + "sourceSha256", row.sourceSha256());
        putOptional(data, prefix + "outputSha256", row.outputSha256());
        writeSourceDiagnostic(data, prefix + "issue", row.issue(), Problem.SOURCE_CHANGED.name());
        putOptional(data, prefix + "detectedPixelFormat", row.detectedPixelFormat());
        putOptional(data, prefix + "detectedTrack", row.detectedTrack()
                .map(track -> String.join(":", track.type(), track.codec(), track.tag())));
        row.result().ifPresent(result -> {
            put(data, prefix + "result.path", result.destination());
            put(data, prefix + "result.target", result.targetVmaf());
            put(data, prefix + "result.crf", result.crf());
            putOptional(data, prefix + "result.vmaf", result.vmafScore());
            put(data, prefix + "result.sourceBytes", result.sourceBytes());
            put(data, prefix + "result.candidateBytes", result.candidateBytes());
            putOptional(data, prefix + "result.rejection", result.rejectionCode());
            put(data, prefix + "result.cleanupWarning", result.cleanupWarning());
            putOptional(data, prefix + "result.audioCodec", result.outputAudioCodec());
            result.passage().ifPresent(passage -> writePassage(data, prefix + "result.passage.", passage));
            result.chroma().ifPresent(chroma -> writeChroma(data, prefix + "result.chroma.", chroma));
            for (StageCost cost : result.costs()) {
                String key = prefix + "result.cost." + cost.step().name();
                put(data, key + ".elapsed", cost.elapsed());
                cost.observedTemporaryBytes().ifPresent(size -> put(data, key + ".temporaryBytes", size));
            }
        });
    }

    private static StoredRow readRow(Properties data, String prefix) {
        var result = optional(data, prefix + "result.path", BatchStateCodec::approvedPath)
                .map(path -> new Av1ConversionResult(path, integer(data, prefix + "result.target"),
                        integer(data, prefix + "result.crf"), optional(data, prefix + "result.vmaf", BigDecimal::new),
                        longValue(data, prefix + "result.sourceBytes"), longValue(data, prefix + "result.candidateBytes"),
                        optional(data, prefix + "result.rejection", Function.identity()),
                        booleanValue(data, prefix + "result.cleanupWarning"),
                        readPassage(data, prefix + "result.passage."),
                        optional(data, prefix + "result.audioCodec", Function.identity()),
                        readCosts(data, prefix + "result.cost."),
                        readChroma(data, prefix + "result.chroma.")));
        return new StoredRow(Phase.valueOf(required(data, prefix + "phase")), result,
                optional(data, prefix + "sourceSha256", Function.identity()),
                optional(data, prefix + "outputSha256", Function.identity()),
                readSourceDiagnostic(data, prefix + "issue", Problem.SOURCE_CHANGED.name()),
                optional(data, prefix + "detectedPixelFormat", Function.identity()),
                optional(data, prefix + "detectedTrack", BatchStateCodec::readDetectedTrack));
    }

    private static DetectedTrack readDetectedTrack(String encoded) {
        String[] parts = encoded.split(":", -1);
        if (parts.length != 3) {
            throw new IllegalArgumentException("Invalid stored track diagnostic");
        }
        return new DetectedTrack(parts[0], parts[1], parts[2]);
    }

    private static void writeSourceDiagnostic(Properties data, String key, Optional<String> value, String legacyCode) {
        // Keep the entry or result blocked when an older release reads the unchanged schema.
        if (value.filter(DOWNLOAD_REQUIRED::equals).isPresent()) {
            put(data, key, legacyCode);
            put(data, key + DOWNLOAD_DETAIL, true);
        } else {
            putOptional(data, key, value);
        }
    }

    private static Optional<String> readSourceDiagnostic(Properties data, String key, String legacyCode) {
        var value = optional(data, key, Function.identity());
        if (!data.containsKey(key + DOWNLOAD_DETAIL)) {
            return value;
        }
        if (!booleanValue(data, key + DOWNLOAD_DETAIL) || value.filter(legacyCode::equals).isEmpty()) {
            throw new IllegalArgumentException("Invalid source download diagnostic");
        }
        return Optional.of(DOWNLOAD_REQUIRED);
    }

    private static List<StageCost> readCosts(Properties data, String prefix) {
        var costs = new ArrayList<StageCost>();
        for (ConversionStage step : ConversionStage.values()) {
            String key = prefix + step.name();
            optional(data, key + ".elapsed", Duration::parse).ifPresent(elapsed -> {
                var size = optional(data, key + ".temporaryBytes", Long::parseLong);
                costs.add(new StageCost(step, elapsed, size.isPresent() ? OptionalLong.of(size.orElseThrow())
                        : OptionalLong.empty()));
            });
        }
        return List.copyOf(costs);
    }

    private static void writePassage(Properties data, String prefix, PassageReport passage) {
        put(data, prefix + "p5", passage.percentile5());
        put(data, prefix + "worst", passage.worstScore());
        put(data, prefix + "start", passage.start());
        put(data, prefix + "duration", passage.duration());
        put(data, prefix + "firstFrame", passage.firstFrame());
        put(data, prefix + "frameCount", passage.frameCount());
    }

    private static Optional<PassageReport> readPassage(Properties data, String prefix) {
        return optional(data, prefix + "p5", BigDecimal::new)
                .map(p5 -> new PassageReport(p5, new BigDecimal(required(data, prefix + "worst")),
                        Duration.parse(required(data, prefix + "start")), Duration.parse(required(data, prefix + "duration")),
                        longValue(data, prefix + "firstFrame"), longValue(data, prefix + "frameCount")));
    }

    private static void writeChroma(Properties data, String prefix, ChromaReport chroma) {
        put(data, prefix + "frames", chroma.frameCount());
        put(data, prefix + "minimumCbPsnr", chroma.minimumCbPsnr());
        put(data, prefix + "minimumCrPsnr", chroma.minimumCrPsnr());
        put(data, prefix + "minimumRequiredPsnr", chroma.minimumRequiredPsnr());
    }

    private static Optional<ChromaReport> readChroma(Properties data, String prefix) {
        return optional(data, prefix + "frames", Long::parseLong)
                .map(frames -> new ChromaReport(frames, new BigDecimal(required(data, prefix + "minimumCbPsnr")),
                        new BigDecimal(required(data, prefix + "minimumCrPsnr")),
                        new BigDecimal(required(data, prefix + "minimumRequiredPsnr"))));
    }

    static Properties newDocument() {
        var properties = new Properties();
        properties.setProperty("schema", "2");
        return properties;
    }

    static void requireSchema(Properties properties) throws IOException {
        String version = properties.getProperty("schema");
        if (!"1".equals(version) && !"2".equals(version)) {
            throw new IOException("Unsupported Slimdeo state format");
        }
    }

    static void put(Properties data, String name, Object value) {
        data.setProperty(name, value.toString());
    }

    static void putOptional(Properties data, String name, Optional<?> value) {
        value.ifPresent(item -> put(data, name, item));
    }

    private static String required(Properties data, String name) {
        String value = data.getProperty(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing state field: " + name);
        }
        return value;
    }

    private static <T> Optional<T> optional(Properties data, String name, Function<String, T> convert) {
        return Optional.ofNullable(data.getProperty(name)).map(convert);
    }

    private static int integer(Properties data, String name) {
        return Integer.parseInt(required(data, name));
    }

    private static long longValue(Properties data, String name) {
        return Long.parseLong(required(data, name));
    }

    private static boolean booleanValue(Properties data, String name) {
        return switch (required(data, name)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("Invalid boolean field: " + name);
        };
    }

    private static Path approvedPath(String value) {
        Path path = Path.of(value);
        if (!path.isAbsolute() || !path.equals(path.normalize())) {
            throw new IllegalArgumentException("Expected an absolute normalized path");
        }
        return path;
    }

}
