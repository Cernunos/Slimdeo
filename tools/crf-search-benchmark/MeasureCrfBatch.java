// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.bootstrap;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.BatchStoreException;
import cernunos.slimdeo.application.batch.BatchRunControl;
import cernunos.slimdeo.application.batch.RunPreparation;
import cernunos.slimdeo.application.batch.ExecutionTiming;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.StageCost;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.QualityTarget;

/** Drives the real batch planner, durable conversion and report without launching JavaFX. */
public final class MeasureCrfBatch {
    private static final String MANIFEST = "id\tgroup\tpath\tprofile\tcohort";
    private static final String METRICS = "id\tgroup\tprofile\tcohort\tstate\treason\tsource_bytes\tcandidate_bytes"
            + "\tpublished_bytes\tcrf\tfull_vmaf\tvalidation_ms\tsampling_ms\tencoding_ms\tverification_ms\tpublication_ms"
            + "\tpeak_temporary_bytes\tchroma_frames\tchroma_min_cb_psnr\tchroma_min_cr_psnr\tchroma_required_psnr"
            + "\toriginal_unchanged";
    private static final String BATCH = "target\trows\tready\tpublished\telapsed_ms\tplanning_ms\tconversion_ms\trestore_ms"
            + "\treport_ms\tsource_bytes_total\tsource_bytes_published\tpublished_bytes\tsaved_bytes";
    private static final Pattern LABEL = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}");

    private MeasureCrfBatch() { }

    public static void main(String[] args) throws IOException, InterruptedException {
        if (args.length != 3) {
            throw new IllegalArgumentException("Expected a new work directory, a VMAF target and a TSV manifest");
        }
        Path work = Path.of(args[0]).toAbsolutePath().normalize();
        int target = QualityTarget.forPoints(Integer.parseInt(args[1])).points();
        List<Source> sources = readManifest(Path.of(args[2]).toAbsolutePath().normalize());
        Files.createDirectory(work);
        Path published = Files.createDirectory(work.resolve("published"));
        var application = DesktopComponents.create(Optional.of(work.resolve("state")));
        List<SourceIdentity> originals = measureSources(application.files(), sources);
        var batch = measure(application, work, published, target, sources);
        writeMetrics(work, sources, originals, application.files(), batch.snapshot());
        writeBatch(work, originals, batch);
    }

    private static List<Source> readManifest(Path manifest) throws IOException {
        var lines = Files.readAllLines(manifest);
        if (lines.size() < 2 || !MANIFEST.equals(lines.getFirst())) {
            throw new IllegalArgumentException("Expected a TSV manifest with id, group, path, profile and cohort columns");
        }
        var sources = new ArrayList<Source>();
        var ids = new HashSet<String>();
        var paths = new HashSet<Path>();
        for (int index = 1; index < lines.size(); index++) {
            String[] fields = lines.get(index).split("\t", -1);
            if (fields.length != 5 || !validLabel(fields[0]) || !validLabel(fields[1]) || fields[2].isBlank()
                    || !validLabel(fields[3]) || !validLabel(fields[4])) {
                throw new IllegalArgumentException("Invalid manifest row " + (index + 1));
            }
            Path path = manifest.getParent().resolve(fields[2]).normalize();
            if (!ids.add(fields[0]) || !paths.add(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalArgumentException("Each manifest row needs a unique ID and a distinct regular source");
            }
            sources.add(new Source(fields[0], fields[1], path, fields[3], fields[4]));
        }
        return List.copyOf(sources);
    }

    private static boolean validLabel(String value) {
        return LABEL.matcher(value).matches();
    }

    private static List<SourceIdentity> measureSources(BatchFiles files, List<Source> sources)
            throws IOException, InterruptedException {
        var originals = new ArrayList<SourceIdentity>();
        for (Source source : sources) {
            int row = originals.size() + 1;
            long bytes = files.sourceIdentity(source.path()).orElseThrow(() -> new IOException("Corpus source unavailable")).sizeBytes();
            originals.add(new SourceIdentity(bytes, corpusDigest(files, source.path(), row, "CORPUS_INITIAL_FINGERPRINT")));
        }
        return List.copyOf(originals);
    }

    private static String corpusDigest(BatchFiles files, Path path, int row, String stage)
            throws IOException, InterruptedException {
        corpusProgress(row, stage, Optional.empty());
        return files.sha256(path, read -> corpusProgress(row, stage, Optional.of(read)));
    }

    private static void corpusProgress(int row, String stage, Optional<ReadProgress> read) {
        String fraction = read.filter(value -> value.fraction().isPresent())
                .map(value -> String.format(Locale.ROOT, "%.4f", value.fraction().orElseThrow())).orElse("-");
        String bytes = read.map(value -> Long.toString(value.bytesRead())).orElse("-");
        String total = read.map(value -> Long.toString(value.expectedBytes())).orElse("-");
        String elapsed = read.map(value -> Long.toString(value.elapsed().toMillis())).orElse("-");
        String rate = read.filter(value -> value.bytesPerSecond().isPresent())
                .map(value -> Long.toString(Math.round(value.bytesPerSecond().orElseThrow()))).orElse("-");
        System.out.printf("SLIMDEO_PROGRESS row=%d state=RUNNING stage=%s attempt=- fraction=%s bytes=%s total=%s average_bps=%s elapsed_ms=%s%n",
                row, stage, fraction, bytes, total, rate, elapsed);
        System.out.flush();
    }

    private static BatchMeasurement measure(DesktopComponents application, Path work, Path published, int target,
                                             List<Source> sources) throws IOException, InterruptedException {
        var recipe = new BatchRecipe(target, AudioMode.AUTO, VideoTreatment.PRESERVE);
        var request = new BatchRequest(sources.stream().map(Source::path).toList(), List.of(), Optional.of(published),
                false, BatchRequest.DEFAULT_SUFFIX, Set.of(), Optional.of("capture-{index}"), recipe, Set.of(), Map.of());
        long start = System.nanoTime();
        var plan = application.planner().plan(request);
        long planned = System.nanoTime();
        var log = new ProgressLog();
        var control = new BatchRunControl(order -> { }, log::preparing);
        try (var ticker = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory())) {
            ticker.scheduleAtFixedRate(control::heartbeat, 250, 250, TimeUnit.MILLISECONDS);
            application.batches().start(plan, target, recipe.audioMode(), recipe.videoTreatment(), log, control);
        }
        long converted = System.nanoTime();
        Snapshot snapshot = application.batches().restore().orElseThrow();
        long restored = System.nanoTime();
        application.batches().exportDiagnosticReport(snapshot.id(), work.resolve("report.json"));
        long reported = System.nanoTime();
        try {
            application.batches().export(work.resolve("attempts.csv"));
        } catch (BatchStoreException noAttempts) {
            if (noAttempts.reason() != BatchStoreException.Reason.NO_ATTEMPTS) {
                throw noAttempts;
            }
        }
        return new BatchMeasurement(snapshot, reported - start, planned - start, converted - planned,
                restored - converted, reported - restored);
    }

    /** Consumes the same typed application snapshots as the GUI; never prints a filename, digest or error text. */
    private static final class ProgressLog implements Consumer<Update> {
        private String previous = "";
        private long previousTime;

        void preparing(RunPreparation preparation) {
            var stage = "PREPARATION_" + preparation.phase().name();
            var read = preparation.read();
            String key = stage + ":" + read.map(ReadProgress::purpose);
            if (!allow(key, read)) {
                return;
            }
            System.out.printf("SLIMDEO_PROGRESS row=0 state=RUNNING stage=%s attempt=- fraction=%s %s%s%s%n",
                    stage, fraction(preparation.fraction()), readFields(read), timingFields(preparation.timing()),
                    purposeField(read) + pendingField(preparation.timing()));
            System.out.flush();
        }

        @Override
        public void accept(Update update) {
            String stage = update.step().map(Enum::name).orElse("-");
            String attempt = update.attempt().isPresent() ? Integer.toString(update.attempt().getAsInt()) : "-";
            var read = update.fingerprint();
            String key = update.index() + ":" + update.state() + ":" + stage + ":" + attempt + ":"
                    + read.map(ReadProgress::purpose) + ":" + update.attemptDetails();
            if (!allow(key, read)) {
                return;
            }
            String fraction = fraction(update.progress());
            var details = update.attemptDetails();
            var invocation = details.flatMap(value -> value.invocation());
            String maximum = details.map(value -> Integer.toString(value.maximumAttempts())).orElse("-");
            String encoder = invocation.map(value -> value.encoder().nativeName()).orElse("-");
            String kind = invocation.map(value -> value.encoder().settingName().replace(' ', '_').toUpperCase(Locale.ROOT)).orElse("-");
            String setting = invocation.filter(value -> value.qualitySetting().isPresent())
                    .map(value -> Integer.toString(value.qualitySetting().orElseThrow())).orElse("-");
            System.out.printf("SLIMDEO_PROGRESS row=%d state=%s stage=%s attempt=%s fraction=%s %s max_attempts=%s encoder=%s setting_kind=%s setting=%s%s%s%n",
                    update.index() + 1, update.state(), stage, attempt, fraction, readFields(read), maximum, encoder, kind, setting,
                    timingFields(update.timing()), purposeField(read) + pendingField(update.timing()));
            System.out.flush();
        }

        private boolean allow(String key, Optional<ReadProgress> read) {
            long now = System.nanoTime();
            boolean completedRead = read.filter(value -> value.fraction().orElse(0) == 1).isPresent();
            if (previous.equals(key) && now - previousTime < 1_000_000_000L && !completedRead) {
                return false;
            }
            previous = key;
            previousTime = now;
            return true;
        }

        private static String fraction(java.util.OptionalDouble fraction) {
            return fraction.isPresent() ? String.format(Locale.ROOT, "%.4f", fraction.getAsDouble()) : "-";
        }

        private static String readFields(Optional<ReadProgress> read) {
            String bytes = read.map(value -> Long.toString(value.bytesRead())).orElse("-");
            String total = read.map(value -> Long.toString(value.expectedBytes())).orElse("-");
            String elapsed = read.map(value -> Long.toString(value.elapsed().toMillis())).orElse("-");
            String rate = read.filter(value -> value.bytesPerSecond().isPresent())
                    .map(value -> Long.toString(Math.round(value.bytesPerSecond().orElseThrow()))).orElse("-");
            return String.format(Locale.ROOT, "bytes=%s total=%s average_bps=%s elapsed_ms=%s", bytes, total, rate, elapsed);
        }

        private static String purposeField(Optional<ReadProgress> read) {
            return read.map(value -> " read_purpose=" + value.purpose()).orElse("");
        }

        private static String pendingField(Optional<ExecutionTiming> observation) {
            return observation.flatMap(ExecutionTiming::pendingOperation)
                    .map(pending -> " pending_operation=" + pending.kind() + " pending_ms=" + pending.elapsed().toMillis())
                    .orElse("");
        }

        private static String timingFields(Optional<ExecutionTiming> observation) {
            return observation.map(timing -> String.format(Locale.ROOT,
                    " batch_ms=%d row_ms=%d stage_ms=%d since_change_ms=%d activity=%s eta_ms=%s heartbeat=%d",
                    timing.batchElapsed().toMillis(), timing.rowElapsed().toMillis(), timing.stageElapsed().toMillis(),
                    timing.sinceChange().toMillis(), timing.activity(),
                    timing.operationEta().map(value -> Long.toString(value.toMillis())).orElse("-"),
                    timing.heartbeat() ? 1 : 0)).orElse("");
        }
    }

    private static void writeMetrics(Path work, List<Source> sources, List<SourceIdentity> originals, BatchFiles files,
                                     Snapshot snapshot) throws IOException, InterruptedException {
        var updates = new HashMap<Integer, Update>();
        snapshot.updates().forEach(update -> updates.put(update.index(), update));
        if (snapshot.plan().entries().size() != sources.size()) {
            throw new IllegalStateException("The saved lot must contain the same rows as the manifest");
        }
        var lines = new ArrayList<String>();
        lines.add(METRICS);
        for (int index = 0; index < sources.size(); index++) {
            Source source = sources.get(index);
            SourceIdentity original = originals.get(index);
            Update update = updates.get(index);
            var entry = snapshot.plan().entries().get(index);
            if (!entry.source().equals(source.path())) {
                throw new IllegalStateException("Different source order in the saved lot");
            }
            boolean unchanged = files.sourceIdentity(source.path()).filter(identity -> identity.sizeBytes() == original.bytes()).isPresent()
                    && corpusDigest(files, source.path(), index + 1, "CORPUS_FINAL_FINGERPRINT").equals(original.digest());
            String state = update == null ? "BLOCKED" : update.state().name();
            String reason = update == null ? entry.problem().map(Enum::name).orElseThrow() : reason(update);
            var result = update == null ? Optional.<Av1ConversionResult>empty() : update.result();
            long published = publishedBytes(update);
            if (published == 0 && entry.destination().filter(path -> Files.exists(path, LinkOption.NOFOLLOW_LINKS)).isPresent()) {
                throw new IOException("A destination exists without a recorded publication for row " + (index + 1));
            }
            lines.add(row(source, original.bytes(), state, reason, result, published, unchanged));
        }
        Files.write(work.resolve("metrics.tsv"), lines);
    }

    private static String reason(Update update) {
        return update.result().flatMap(Av1ConversionResult::rejectionCode)
                .or(() -> update.error().map(failure -> switch (failure) {
                    case UnsupportedSourceException unsupported -> unsupported.issueCode();
                    case ConversionFailure conversion -> conversion.issueCode();
                    case ConversionPreflightException preflight -> preflight.reason().name();
                    default -> update.state().name();
                })).orElse("");
    }

    private static long publishedBytes(Update update) throws IOException {
        if (update == null || update.state() != State.PUBLISHED) {
            return 0;
        }
        var result = update.result().orElseThrow();
        if (update.outputStatus().filter(PublishedOutputStatus.MATCHES::equals).isEmpty()
                || Files.size(result.destination()) != result.candidateBytes()) {
            throw new IOException("The published output differs from the saved evidence for row " + (update.index() + 1));
        }
        return result.candidateBytes();
    }

    private static String row(Source source, long sourceBytes, String state, String reason,
                              Optional<Av1ConversionResult> result, long published, boolean unchanged) {
        List<String> fields = new ArrayList<>(List.of(source.id(), source.group(), source.profile(), source.cohort(), state,
                reason, Long.toString(sourceBytes), cell(result.map(Av1ConversionResult::candidateBytes)),
                Long.toString(published), cell(result.map(Av1ConversionResult::crf)),
                cell(result.flatMap(Av1ConversionResult::vmafScore).map(BigDecimal::toPlainString))));
        List<StageCost> costs = result.map(Av1ConversionResult::costs).orElseGet(List::of);
        for (ConversionStage stage : ConversionStage.values()) {
            fields.add(cell(costs.stream().filter(cost -> cost.step() == stage).findFirst().map(StageCost::elapsed)
                    .map(Duration::toNanos).map(MeasureCrfBatch::milliseconds)));
        }
        var peak = costs.stream().flatMapToLong(cost -> cost.observedTemporaryBytes().stream()).max();
        fields.add(peak.isPresent() ? Long.toString(peak.getAsLong()) : "");
        var chroma = result.flatMap(Av1ConversionResult::chroma);
        fields.add(cell(chroma.map(report -> report.frameCount())));
        fields.add(cell(chroma.map(report -> report.minimumCbPsnr().toPlainString())));
        fields.add(cell(chroma.map(report -> report.minimumCrPsnr().toPlainString())));
        fields.add(cell(chroma.map(report -> report.minimumRequiredPsnr().toPlainString())));
        fields.add(Boolean.toString(unchanged));
        return String.join("\t", fields);
    }

    private static void writeBatch(Path work, List<SourceIdentity> originals, BatchMeasurement batch) throws IOException {
        var saved = batch.snapshot().savings().overall();
        String elapsed = milliseconds(batch.elapsed());
        String line = String.join("\t", Integer.toString(batch.snapshot().targetVmaf()), Integer.toString(originals.size()),
                Long.toString(batch.snapshot().plan().readyCount()), Integer.toString(saved.available()), elapsed,
                milliseconds(batch.planning()), milliseconds(batch.conversion()), milliseconds(batch.restore()),
                milliseconds(batch.report()), Long.toString(originals.stream().mapToLong(SourceIdentity::bytes).sum()),
                saved.sourceBytes().toString(), saved.mkvBytes().toString(), saved.savedBytes().toString());
        Files.write(work.resolve("batch.tsv"), List.of(BATCH, line));
    }

    private static String milliseconds(long nanos) {
        return BigDecimal.valueOf(nanos, 6).toPlainString();
    }

    private static String cell(Optional<?> value) {
        return value.map(Objects::toString).orElse("");
    }

    private record Source(String id, String group, Path path, String profile, String cohort) { }

    private record SourceIdentity(long bytes, String digest) { }

    private record BatchMeasurement(Snapshot snapshot, long elapsed, long planning, long conversion, long restore,
                                    long report) { }
}
