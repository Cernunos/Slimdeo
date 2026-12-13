// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.file.FileAlreadyExistsException;
import java.text.DecimalFormatSymbols;
import java.text.MessageFormat;
import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.ResourceBundle;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch.Estimate;
import cernunos.slimdeo.application.batch.BatchActionException;
import cernunos.slimdeo.application.batch.BatchHistory;
import cernunos.slimdeo.application.batch.BatchStoreException;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.batch.PlanAv1Batch.ImportResult;
import cernunos.slimdeo.application.collections.FolderCollectionException;
import cernunos.slimdeo.application.conversion.Av1Analysis;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.conversion.MkvSizeEstimate;
import cernunos.slimdeo.application.conversion.PassageReport;
import cernunos.slimdeo.application.conversion.StageCost;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.application.files.BatchFiles.ScanIssue;
import cernunos.slimdeo.application.history.AttemptHistory.RecipeGroup;
import cernunos.slimdeo.application.history.AttemptHistory.Report;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.application.inspection.VideoInfo.Details;
import cernunos.slimdeo.application.inspection.VideoInfo.Track;
import cernunos.slimdeo.application.inspection.VideoInspectionException;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;

/** Loads one language and lets ResourceBundle resolve the English fallback. */
final class Messages {
    private enum AnalysisStatus { TARGET_MET, BELOW_TARGET, UNSUPPORTED, DOWNLOAD_REQUIRED, FAILED }

    private final Locale locale;
    private final boolean bundledTools;
    private final ResourceBundle bundle;

    Messages(Locale locale) {
        this(locale, false);
    }

    Messages(Locale locale, boolean bundledTools) {
        this.locale = locale;
        this.bundledTools = bundledTools;
        bundle = DesktopLanguages.catalog(locale);
    }

    String text(String key) {
        return bundle.getString(key);
    }

    String format(String key, Object... arguments) {
        return new MessageFormat(text(key), locale).format(arguments);
    }

    String inspectionError(Throwable error) {
        if (error instanceof VideoInspectionException failure) {
            if (bundledTools && failure.reason() == VideoInspectionException.Reason.PROBE_UNAVAILABLE) {
                return text("tools.bundleRepair");
            }
            String explanation = text("error." + failure.reason().name());
            return failure.diagnostic().isBlank() ? explanation : explanation + "\n\n" + failure.diagnostic();
        }
        return text("error.unexpected");
    }

    String videoInformation(VideoInfo video) {
        String duration = video.duration().map(this::formatDuration)
                .orElseGet(() -> text("report.unknownDuration"));
        String pixels = video.pixelFormat().isBlank() ? text("report.unknownPixelFormat") : video.pixelFormat();
        var lines = new ArrayList<>(List.of(
                format("report.codec", video.codec()),
                format("report.dimensions", Integer.toString(video.width()), Integer.toString(video.height())),
                format("report.pixelFormat", pixels),
                format("report.duration", duration),
                format("report.fileSize", video.fileSizeBytes())));
        video.details().ifPresent(details -> describeTracks(details, lines));
        return String.join("\n", lines);
    }

    private void describeTracks(Details details, List<String> lines) {
        if (!details.profile().isBlank()) {
            lines.add(format("report.profile", details.profile()));
        }
        var frameRate = NumberFormat.getNumberInstance(locale);
        frameRate.setMaximumFractionDigits(3);
        details.averageFrameRate().ifPresent(rate -> lines.add(format("report.frameRate", frameRate.format(rate))));
        switch (details.fieldOrder()) {
            case "progressive" -> lines.add(format("report.fieldOrder", text("report.progressive")));
            case "tt", "bb", "tb", "bt" -> lines.add(format("report.fieldOrder", text("report.interlaced")));
            default -> { }
        }
        lines.add(format("report.colorTags", declared(details.primaries()), declared(details.transfer()),
                declared(details.matrix()), declared(details.range())));
        if (!details.videoSideData().isEmpty()) {
            lines.add(format("report.videoSideData", String.join(", ", details.videoSideData())));
        }
        lines.add("");
        lines.add(text("report.tracks"));
        for (Track track : details.tracks()) {
            lines.add(describeTrack(track));
        }
        if (details.chapterCount() > 0) {
            lines.add(format("report.chapters", details.chapterCount()));
        }
    }

    private String describeTrack(Track track) {
        String key = "report.track." + track.type();
        String type = bundle.containsKey(key) ? text(key) : text("report.track.other");
        var properties = new ArrayList<String>();
        if (!track.codec().isBlank()) {
            properties.add(track.codec());
        }
        if (!track.tag().isBlank() && !"[0][0][0][0]".equals(track.tag()) && !track.tag().equals(track.codec())) {
            properties.add(track.tag());
        }
        track.channels().ifPresent(value -> properties.add(format("report.track.channels", value)));
        track.sampleRate().ifPresent(value -> properties.add(format("report.track.sampleRate", value)));
        track.bitsPerSample().ifPresent(value -> properties.add(format("report.track.bits", value)));
        return properties.isEmpty() ? type : format("report.track.properties", type, String.join(" · ", properties));
    }

    private String declared(String property) {
        return property.isBlank() || "unknown".equals(property) ? text("report.notDeclared") : property;
    }

    String formatDuration(Duration duration) {
        char separator = DecimalFormatSymbols.getInstance(locale).getDecimalSeparator();
        return String.format(locale, "%d:%02d:%02d%c%03d", duration.toHours(), duration.toMinutesPart(),
                duration.toSecondsPart(), separator, duration.toMillisPart());
    }

    String toolsStatus(EncodingToolStatus tools) {
        var lines = new ArrayList<String>();
        String missing = text(bundledTools ? "tools.bundleNotFound" : "tools.notFound");
        lines.add(format("tools.ffmpegVersion", tools.ffmpegVersion().orElse(missing)));
        lines.add(format("tools.ffprobeVersion", tools.ffprobeVersion().orElse(missing)));
        lines.add(format("tools.svtAv1", toolCapability(tools.ffmpegAvailable(), tools.svtAv1())));
        lines.add(format("tools.vmaf", toolCapability(tools.ffmpegAvailable(), tools.vmaf())));
        if (!tools.ffmpegAvailable() || tools.ffprobeVersion().isEmpty() || !tools.svtAv1() || !tools.vmaf()) {
            lines.add("");
            lines.add(text(bundledTools ? "tools.bundleRepair" : "tools.setupRequired"));
        }
        return String.join("\n", lines);
    }

    private String toolCapability(boolean checked, boolean available) {
        if (!checked) {
            return text("tools.notChecked");
        }
        return text(available ? "tools.present" : "tools.missing");
    }

    String toolsError(Throwable error) {
        return withDiagnostic(text(bundledTools ? "tools.bundleRepair" : "preflight.TOOL_CHECK_FAILED"), error);
    }

    String about(String version, Optional<String> revision, String javaVersion, String system, String architecture) {
        return String.join("\n", format("help.aboutVersion", version)
                        + revision.map(value -> "\n" + format("help.aboutRevision", value)).orElse(""),
                format("help.aboutRuntime", javaVersion, system, architecture),
                "", text(bundledTools ? "help.aboutBundledVideoTools" : "help.aboutVideoTools"));
    }

    String qualityHelp() {
        return String.join("\n\n",
                text("help.qualityScore"),
                text("help.qualityPassages"),
                text("help.qualityPublication"));
    }

    String batchPreview(BatchPlan plan) {
        if (plan.entries().isEmpty()) {
            return text("batch.noVideos");
        }
        long ready = plan.readyCount();
        long excluded = plan.entries().stream().filter(entry -> entry.problem()
                .filter(problem -> problem == BatchPlan.Problem.VERIFIED_OUTPUT_EXCLUDED).isPresent()).count();
        String counts = format("batch.preview", ready, plan.entries().size() - ready - excluded);
        return excluded == 0 ? counts : counts + "  ·  " + format("batch.verified.excludedCount", excluded);
    }

    String batchProblem(BatchPlan.Problem problem) {
        if (problem == BatchPlan.Problem.SOURCE_CHANGED) {
            return text("preflight.SOURCE_CHANGED");
        }
        return text("batch.problem." + problem.name());
    }

    String importSummary(ImportResult result) {
        var lines = new ArrayList<String>();
        if (result.discovery().unavailable()) {
            lines.add(text("batch.import.contentUnavailable"));
        }
        if (result.discovery().limited()) {
            lines.add(text("batch.import.contentLimited"));
        }
        if (result.publicationHistoryPartial()) {
            lines.add(text("batch.verified.partial"));
        }
        if (!result.issues().isEmpty()) {
            lines.add(format("batch.import.skipped", result.issues().size()));
        }
        return String.join("\n", lines);
    }

    String analysisSummary(List<Estimate> estimates) {
        if (estimates.isEmpty()) {
            return text("analysis.summaryEmpty");
        }
        var counts = new EnumMap<AnalysisStatus, Integer>(AnalysisStatus.class);
        BigInteger minimumBytes = BigInteger.ZERO;
        BigInteger maximumBytes = BigInteger.ZERO;
        int covered = 0;
        for (Estimate estimate : estimates) {
            counts.merge(analysisOutcome(estimate), 1, Integer::sum);
            if (estimate.analysis().map(Av1Analysis::mkvSize).orElse(null) instanceof MkvSizeEstimate.Range range) {
                minimumBytes = minimumBytes.add(BigInteger.valueOf(range.minimumBytes()));
                maximumBytes = maximumBytes.add(BigInteger.valueOf(range.maximumBytes()));
                covered++;
            }
        }
        var results = counts.entrySet().stream()
                .map(result -> format("analysis.count." + result.getKey().name(), result.getValue())).toList();
        String total = covered == 0 ? text("analysis.unavailable") : formatMkvRange(minimumBytes, maximumBytes);
        return format("analysis.summary", String.join("  ·  ", results)) + "\n"
                + format("analysis.mkv.summary", total, covered, estimates.size());
    }

    String analysisStatus(Estimate estimate) {
        return text("analysis.status." + analysisOutcome(estimate).name());
    }

    String analysisCell(Estimate estimate) {
        String size = estimate.analysis().map(Av1Analysis::mkvSize).map(this::analysisMkvValue)
                .orElseGet(() -> text("analysis.unavailable"));
        return analysisStatus(estimate) + "\n" + size;
    }

    private static AnalysisStatus analysisOutcome(Estimate estimate) {
        return switch (estimate.error().orElse(null)) {
            case ConversionPreflightException failure when failure.reason() == ConversionPreflightException.Reason.SOURCE_DOWNLOAD_REQUIRED ->
                    AnalysisStatus.DOWNLOAD_REQUIRED;
            case UnsupportedSourceException _ -> AnalysisStatus.UNSUPPORTED;
            case null -> estimate.analysis().orElseThrow().reachesSampleTarget() ? AnalysisStatus.TARGET_MET : AnalysisStatus.BELOW_TARGET;
            default -> AnalysisStatus.FAILED;
        };
    }

    String analysisDetails(Estimate estimate) {
        if (estimate.error().isPresent()) {
            return analysisError(estimate.error().orElseThrow()) + "\n\n" + text("analysis.unmeasured") + "\n"
                    + format("analysis.mkv.detail", text("analysis.unavailable"));
        }
        Av1Analysis analysis = estimate.analysis().orElseThrow();
        String score = format("analysis.score", formatScore(analysis.sampledVmaf(), 6));
        String threshold = format("conversion.result.target", estimate.targetVmaf());
        var lines = new ArrayList<>(List.of(
                text(analysis.reachesSampleTarget() ? "analysis.atTarget" : "analysis.belowTarget"),
                score + "  ·  " + threshold,
                format("analysis.mkv.detail", analysisMkvValue(analysis.mkvSize()))));
        if (analysis.mkvSize() instanceof MkvSizeEstimate.Unavailable reason) {
            lines.add(text("analysis.mkv.reason." + reason.name()));
        }
        lines.addAll(List.of(
                format("analysis.estimate", analysis.estimatedVideoBytes().isPresent()
                        ? fileSize(analysis.estimatedVideoBytes().getAsLong()) : text("analysis.unavailable")),
                format("analysis.sourceSize", fileSize(analysis.sourceBytes())),
                "", text("analysis.scope"), "", format("analysis.setting", analysis.crf())));
        appendStageCosts(lines, analysis.costs());
        return String.join("\n", lines);
    }

    private String analysisMkvValue(MkvSizeEstimate estimate) {
        if (estimate instanceof MkvSizeEstimate.Range range) {
            return formatMkvRange(BigInteger.valueOf(range.minimumBytes()), BigInteger.valueOf(range.maximumBytes()));
        }
        return text("analysis.unavailable");
    }

    private String formatMkvRange(BigInteger minimum, BigInteger maximum) {
        return format("analysis.mkv.range", formatMkvBound(minimum, RoundingMode.FLOOR),
                formatMkvBound(maximum, RoundingMode.CEILING));
    }

    private String formatMkvBound(BigInteger bytes, RoundingMode rounding) {
        BigDecimal value = new BigDecimal(bytes);
        BigDecimal factor = BigDecimal.valueOf(1024);
        int unit = 0;
        while (value.compareTo(factor) >= 0 && unit < 6) {
            value = value.divide(factor);
            unit++;
        }
        return format("size.value", value.setScale(unit == 0 ? 0 : 2, rounding), text("size.unit." + unit));
    }

    String analysisError(Throwable error) {
        if (error instanceof ConversionPreflightException || error instanceof UnsupportedSourceException) {
            return conversionError(error);
        }
        return withDiagnostic(text("analysis.error"), error);
    }

    String audioMode(AudioMode mode) {
        return text("batch.audio." + mode.name());
    }

    String observedSetting(RecipeGroup group) {
        String identity = group.recipeId();
        String encoder = identity.startsWith("svt-av1-") ? "SVT-AV1"
                : identity.startsWith("libaom-av1-") ? "libaom AV1" : identity;
        return format("history.settingCell", encoder, group.crf());
    }

    String observedProofPolicy(RecipeGroup group) {
        return text("history.proof." + group.proofPolicy().name());
    }

    String observedGain(BigDecimal percentage) {
        var format = NumberFormat.getPercentInstance(locale);
        format.setMaximumFractionDigits(2);
        return format.format(percentage.movePointLeft(2));
    }

    String observedDetails(RecipeGroup group) {
        var source = group.source();
        return String.join("\n",
                format("history.detail.source", declared(source.profile()), observedFrameRate(source.frameRate())),
                format("report.colorTags", declared(source.primaries()), declared(source.transfer()),
                        declared(source.matrix()), declared(source.range())),
                format("history.detail.recipe", group.recipeId(), group.preset(), audioMode(group.audioMode())),
                text("history.detail.proof." + group.proofPolicy().name()),
                format("history.detail.tools", group.ffmpegVersion(), group.ffprobeVersion(),
                        group.modelName(), group.modelVersion()));
    }

    private String observedFrameRate(String rate) {
        try {
            return formatScore(new BigDecimal(rate), 3);
        } catch (NumberFormatException missing) {
            return text("report.notDeclared");
        }
    }

    String observedCoverage(Report report) {
        var lines = new ArrayList<String>();
        if (report.summaries().isEmpty()) {
            lines.add(text("history.empty"));
        }
        if (report.ignoredAttempts() > 0) {
            lines.add(format("history.ignored", report.ignoredAttempts()));
        }
        if (report.duplicateAttempts() > 0) {
            lines.add(format("history.duplicates", report.duplicateAttempts()));
        }
        return String.join("\n", lines);
    }

    String observedHistoryError(Throwable error) {
        boolean inUse = error instanceof BatchStoreException failure && failure.reason() == BatchStoreException.Reason.IN_USE;
        return text(inUse ? "history.inUse" : "history.error");
    }

    String savedBatchSettings(Snapshot snapshot) {
        return batchSettings("batch.saved", snapshot);
    }

    String archivedBatchSettings(Snapshot snapshot) {
        return batchSettings("batch.history.saved", snapshot);
    }

    private String batchSettings(String key, Snapshot snapshot) {
        String rendering = snapshot.videoTreatment().lut()
                .map(lut -> format("batch.rendering.savedLut", lut.path().getFileName()))
                .orElseGet(() -> text("batch.rendering.savedOriginal"));
        String summary = format(key, snapshot.targetVmaf(), audioMode(snapshot.audioMode()), rendering);
        long overrides = snapshot.plan().entries().stream().filter(entry -> entry.recipeOverride().isPresent()).count();
        return overrides == 0 ? summary : summary + " · " + format("batch.selection.count", overrides);
    }

    String rowRecipe(BatchRecipe recipe) {
        String rendering = recipe.videoTreatment().lut()
                .map(lut -> format("batch.rendering.savedLut", lut.path().getFileName()))
                .orElseGet(() -> text("batch.rendering.savedOriginal"));
        return format("batch.selection.detail", recipe.targetVmaf(), audioMode(recipe.audioMode()), rendering);
    }

    String archiveDate(Instant instant) {
        return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                .withLocale(locale).withZone(ZoneId.systemDefault()).format(instant);
    }

    String archivedVideos(BatchHistory.Entry entry) {
        return switch (entry.rowCount()) {
            case 0 -> text("batch.history.noVideos");
            case 1 -> entry.firstSourceName();
            default -> format("batch.history.videoCount", entry.firstSourceName(), entry.rowCount());
        };
    }

    String archiveLabel(BatchHistory.Entry entry) {
        return format("batch.history.label", archiveDate(entry.archivedAt()), archivedVideos(entry));
    }

    String archivedDecisions(BatchHistory.Entry entry) {
        var counts = new ArrayList<String>();
        for (var outcome : BatchHistoryFilter.values()) {
            int count = outcome.count(entry);
            if (outcome != BatchHistoryFilter.ALL && count > 0) {
                counts.add(format("batch.results.outcome." + outcome.name(), count));
            }
        }
        return String.join(" · ", counts);
    }

    String batchActionError(Throwable error) {
        if (error instanceof BatchActionException failure) {
            return text("batch.action.error." + failure.reason().name());
        }
        return error instanceof BatchStoreException ? queueError(error) : text("batch.action.error.unexpected");
    }

    String batchHistoryError(Throwable error) {
        return error instanceof BatchStoreException failure && failure.reason() == BatchStoreException.Reason.CHANGED
                ? text("batch.history.changed") : batchActionError(error);
    }

    String collectionError(Throwable error) {
        if (error instanceof FolderCollectionException failure) {
            return text("batch.collections.error." + failure.reason().name());
        }
        if (error instanceof BatchStoreException failure) {
            return switch (failure.reason()) {
                case IN_USE -> text("batch.collections.error.IN_USE");
                case CORRUPT -> text("batch.collections.error.CORRUPT");
                default -> text("batch.collections.error.unavailable");
            };
        }
        return text("batch.collections.error.unavailable");
    }

    String lutError(Throwable error) {
        return error instanceof UnsupportedSourceException ? conversionError(error) : text("batch.rendering.error");
    }

    String batchSavings(BatchReport report) {
        int saved = report.count(BatchReport.Outcome.SAVED);
        if (saved == 0) {
            return "";
        }
        if (report.measuredOutputs() == 0) {
            return text("batch.results.savingsUnavailable");
        }
        String total = format("batch.results.savings", fileSize(report.savedBytes()));
        return report.measuredOutputs() == saved ? total
                : format("batch.results.savingsPartial", total, report.measuredOutputs(), saved);
    }

    String queueError(Throwable error) {
        if (error instanceof BatchStoreException failure) {
            return text("batch.error." + failure.reason().name());
        }
        if (error instanceof FileAlreadyExistsException) {
            return text("batch.journal.exportExists");
        }
        return withDiagnostic(text("batch.error.unexpected"), error);
    }

    String batchStatus(Update update) {
        return hasUnconfirmedOutput(update) ? text("batch.output.status." + outputStatusKey(update))
                : text("batch.state." + update.state().name());
    }

    String batchUpdate(Update update) {
        if (hasUnconfirmedOutput(update)) {
            String description = text("batch.output.detail." + outputStatusKey(update));
            return update.result().map(result -> description + "\n\n" + conversionResult(result, true))
                    .orElse(description + "\n\n" + text("batch.detail.measurementsUnavailable"));
        }
        return update.step().map(step -> text("conversion.progress." + step.name()))
                .or(() -> update.result().map(this::conversionResult))
                .orElseGet(() -> batchOutcomeWithoutResult(update));
    }

    private static boolean hasUnconfirmedOutput(Update update) {
        return update.state() == State.PUBLISHED
                && update.outputStatus().filter(status -> status == PublishedOutputStatus.MATCHES).isEmpty();
    }

    private static String outputStatusKey(Update update) {
        return update.outputStatus().map(PublishedOutputStatus::name).orElse("UNVERIFIED");
    }

    private String batchOutcomeWithoutResult(Update update) {
        String decision = switch (update.state()) {
            case PUBLISHED -> text("batch.detail.publishedWithoutReport");
            case REJECTED -> update.error().map(this::conversionError)
                    .map(reason -> format("batch.detail.rejected", reason))
                    .orElseGet(() -> text("batch.detail.rejectedWithoutReason"));
            case CONFLICT -> text("batch.detail.conflict");
            case FAILED -> update.error().map(this::conversionError)
                    .orElseGet(() -> text("conversion.error.unexpected"));
            case INTERRUPTED -> update.error().map(this::conversionError)
                    .map(reason -> format("batch.detail.recoveryPending", reason))
                    .orElseGet(() -> text("batch.detail.interrupted"));
            case RUNNING, NOT_RUN -> text("batch.state." + update.state().name());
        };
        return switch (update.state()) {
            case RUNNING, NOT_RUN -> decision;
            default -> decision + "\n\n" + text("batch.detail.measurementsUnavailable");
        };
    }

    String phaseProgress(Update update) {
        String label = batchUpdate(update);
        if (update.attempt().isPresent()) {
            label = format("batch.progress.attempt", label, update.attempt().getAsInt());
        }
        if (update.progress().isPresent()) {
            var percent = NumberFormat.getPercentInstance(locale);
            percent.setMaximumFractionDigits(0);
            percent.setRoundingMode(RoundingMode.DOWN);
            label = format("batch.progress.fraction", label, percent.format(update.progress().getAsDouble()));
        }
        return label;
    }

    String importIssue(ScanIssue issue) {
        return format("batch.import.issue", text("batch.import.reason." + issue.reason().name()),
                issue.path().toString());
    }

    String conversionResult(Av1ConversionResult result) {
        return conversionResult(result, false);
    }

    private String conversionResult(Av1ConversionResult result, boolean historical) {
        var lines = new ArrayList<String>();
        boolean sizesKnown = result.sourceBytes() > 0 && result.candidateBytes() > 0;
        boolean smaller = sizesKnown && result.candidateBytes() < result.sourceBytes();
        String rejection = result.rejectionCode().orElse("");
        var score = result.vmafScore()
                .filter(value -> value.signum() >= 0 && value.compareTo(BigDecimal.valueOf(100)) <= 0);
        if (historical) {
            lines.add(text("batch.output.history"));
        } else if (result.published()) {
            boolean meetsTarget = score.filter(value -> value.compareTo(BigDecimal.valueOf(result.targetVmaf())) >= 0)
                    .isPresent();
            lines.add(text(smaller && meetsTarget ? "conversion.result.publishedQualified" : "conversion.result.published"));
        } else {
            lines.add(format("conversion.result.rejected", rejectionReason(result, rejection, sizesKnown)));
            lines.add(conversionStep(ConversionStage.VERIFYING));
        }
        lines.add("");
        lines.add(format("conversion.result.sizes", resultFileSize(result.sourceBytes()),
                resultFileSize(result.candidateBytes())));
        if (result.published() && smaller) {
            lines.add(sizeSaving(result.sourceBytes(), result.candidateBytes()));
        }
        appendQualityEvidence(lines, result, score, rejection);
        result.chroma().ifPresent(report -> {
            String status = text(report.meetsMinimum() ? "conversion.result.chromaPassed" : "conversion.result.chromaBelow");
            lines.add(format("conversion.result.chromaCoverage", report.frameCount(), status));
            lines.add(format("conversion.result.chromaPsnr", formatScore(report.minimumCbPsnr(), 6),
                    formatScore(report.minimumCrPsnr(), 6), formatScore(report.minimumRequiredPsnr(), 2)));
        });
        result.outputAudioCodec().ifPresent(codec -> lines.add(format("conversion.result.audioCodec", audioCodec(codec))));
        if (result.crf() > 0) {
            lines.add(format("conversion.result.crf", result.crf()));
        }
        if (result.cleanupWarning()) {
            lines.add(text("conversion.result.cleanupWarning"));
        } else if (!result.published() && result.candidateBytes() > 0) {
            lines.add(text("conversion.result.candidateDiscarded"));
        }
        appendStageCosts(lines, result.costs());
        return String.join("\n", lines);
    }

    private String rejectionReason(Av1ConversionResult result, String rejection, boolean sizesKnown) {
        if ("NO_SIZE_GAIN".equals(rejection) && sizesKnown) {
            if (result.candidateBytes() == result.sourceBytes()) {
                return text("conversion.rejection.sameSize");
            }
            if (result.candidateBytes() > result.sourceBytes()) {
                return text("conversion.rejection.larger");
            }
        }
        String key = "conversion.rejection." + rejection;
        return text(bundle.containsKey(key) ? key : "conversion.rejection.unknown");
    }

    private String sizeSaving(long sourceBytes, long candidateBytes) {
        long savedBytes = sourceBytes - candidateBytes;
        double fraction = savedBytes / (double) sourceBytes;
        if (fraction < 0.0001) {
            return format("conversion.result.gain", fileSize(savedBytes));
        }
        NumberFormat percent = NumberFormat.getPercentInstance(locale);
        percent.setMaximumFractionDigits(2);
        return format("conversion.result.gainPercent", fileSize(savedBytes), percent.format(fraction));
    }

    private String resultFileSize(long bytes) {
        if (bytes <= 0) {
            return text("conversion.result.sizeUnavailable");
        }
        String readable = fileSize(bytes);
        return bytes < 1024 ? readable : format("conversion.result.sizeWithBytes", readable, bytes);
    }

    private void appendQualityEvidence(List<String> lines, Av1ConversionResult result, Optional<BigDecimal> score,
                                       String rejection) {
        lines.add(format("conversion.result.target", result.targetVmaf()));
        boolean partial = "PARTIAL_VMAF_MEASUREMENT".equals(rejection);
        var reportedScore = score.filter(ignored -> !"MISSING_VMAF_MEASUREMENT".equals(rejection));
        String measure = reportedScore
                .map(value -> format(partial ? "conversion.result.partialVmaf" : "conversion.result.vmaf",
                        formatScore(value, 6)))
                .orElseGet(() -> text("conversion.result.vmafUnavailable"));
        lines.add(measure);
        var reportedPassage = !partial && reportedScore.isPresent() ? result.passage() : Optional.<PassageReport>empty();
        reportedPassage.ifPresent(passage -> {
            lines.add(format("conversion.result.percentile5", formatScore(passage.percentile5(), 2)));
            lines.add(format("conversion.result.worstPassage", formatScore(passage.worstScore(), 2),
                    formatDuration(passage.start()), formatDuration(passage.start().plus(passage.duration()))));
            if (passage.worstScore().compareTo(BigDecimal.valueOf(result.targetVmaf())) < 0) {
                lines.add(format("conversion.result.passageReview", result.targetVmaf()));
            }
        });
        if (result.published() && reportedPassage.isEmpty()) {
            lines.add(text("conversion.result.passageUnavailable"));
        }
    }

    private void appendStageCosts(List<String> lines, List<StageCost> costs) {
        if (costs.isEmpty()) {
            return;
        }
        lines.add("");
        lines.add(text("cost.heading"));
        for (StageCost cost : costs) {
            String step = text("cost.step." + cost.step().name());
            String temporary = cost.observedTemporaryBytes().isPresent()
                    ? fileSize(cost.observedTemporaryBytes().getAsLong()) : text("analysis.unavailable");
            lines.add(format("cost.stepReport", step, formatDuration(cost.elapsed()), temporary));
        }
    }

    String fileSize(double bytes) {
        int unit = 0;
        double value = bytes;
        while (value >= 1024 && unit < 6) {
            value /= 1024;
            unit++;
        }
        return format("size.value", value, text("size.unit." + unit));
    }

    String passageRange(PassageReport passage) {
        return format("passage.range", formatDuration(passage.start()),
                formatDuration(passage.start().plus(passage.duration())));
    }

    String passageError(Throwable error) {
        if (error instanceof ConversionPreflightException) {
            return conversionError(error);
        }
        if (error instanceof BatchStoreException) {
            return queueError(error);
        }
        return text("passage.error.unavailable");
    }

    private String audioCodec(String codec) {
        return switch (codec) {
            case "pcm_s24le", "pcm_s24be" -> text("conversion.result.audio.pcm24");
            default -> codec.toUpperCase(Locale.ROOT);
        };
    }

    private String formatScore(BigDecimal score, int maximumFractionDigits) {
        NumberFormat number = NumberFormat.getNumberInstance(locale);
        number.setMaximumFractionDigits(maximumFractionDigits);
        number.setRoundingMode(RoundingMode.DOWN);
        return number.format(score);
    }

    String conversionError(Throwable error) {
        if (error instanceof FileAlreadyExistsException) {
            return text("conversion.error.destinationExists");
        }
        if (error instanceof ConversionFailure failure) {
            String reason = text("conversion.failure." + failure.reason().name());
            return reason + "\n" + conversionStep(failure.step());
        }
        if (error instanceof ConversionPreflightException failure) {
            if (bundledTools && switch (failure.reason()) {
                case FFMPEG_MISSING, FFPROBE_MISSING, SVT_AV1_MISSING, VMAF_MISSING, TOOL_CHECK_FAILED -> true;
                default -> false;
            }) {
                return text("tools.bundleRepair");
            }
            if (failure.reason() == ConversionPreflightException.Reason.TOOL_CHECK_FAILED
                    && failure.getCause() != null) {
                return toolsError(failure.getCause());
            }
            return text("preflight." + failure.reason().name());
        }
        if (error instanceof UnsupportedSourceException unsupported) {
            return UnsupportedSourceMessages.describe(this, unsupported);
        }
        return withDiagnostic(text("conversion.error.unexpected"), error);
    }

    private String conversionStep(ConversionStage step) {
        return format("conversion.result.step", text("cost.step." + step.name()));
    }

    private static String withDiagnostic(String title, Throwable error) {
        String diagnostic = error.getMessage();
        if (diagnostic == null || diagnostic.isBlank()) {
            return title;
        }
        return title + "\n\n" + (diagnostic.length() > 400 ? diagnostic.substring(0, 400) + "…" : diagnostic);
    }
}
