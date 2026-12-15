// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recipe;
import cernunos.slimdeo.application.history.AttemptHistory.VideoProfile;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegToolsProbe;
import cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;

/** Provides one pre-cutoff view of history to a single benchmark process. */
public final class HistoryHints {
    private static final String PROPERTY_PREFIX = "slimdeo.benchmark.history.";

    private static Map<Path, HistoryHintManifest.Source> evaluation;
    private static Session session;

    private HistoryHints() { }

    public record Decision(String id, OptionalInt crf, String reason, int groups, long elapsedNanos) { }

    public static synchronized Decision advise(Path source, Optional<String> sha, QualityTarget target, Recipe recipe,
                                               VideoTreatment treatment, Optional<VmafMeasurement> observedModel)
            throws InterruptedException {
        long start = System.nanoTime();
        String id = "unknown";
        try {
            var capture = evaluationSources().get(HistoryHintManifest.absolute(source));
            if (capture == null) {
                return abstain(id, "UNKNOWN_SOURCE", start);
            }
            id = capture.id();
            if (sha.isEmpty()) {
                return abstain(id, "SOURCE_IDENTITY_UNAVAILABLE", start);
            }
            if (!treatment.equals(VideoTreatment.PRESERVE)) {
                return abstain(id, "UNSUPPORTED_TREATMENT", start);
            }
            if (recipe.id().isEmpty() || recipe.preset().isEmpty()) {
                return abstain(id, "RECIPE_UNAVAILABLE", start);
            }
            if (observedModel.isEmpty()) {
                return abstain(id, "MODEL_UNAVAILABLE", start);
            }
            return advise(capture, sha.orElseThrow(), target, recipe, observedModel.orElseThrow(), start);
        } catch (IOException | IllegalArgumentException | DateTimeException unavailable) {
            if (Thread.interrupted()) {
                throw new InterruptedException("History lookup interrupted");
            }
            return abstain(id, "HISTORY_UNAVAILABLE", start);
        }
    }

    private static Decision advise(HistoryHintManifest.Source capture, String digest, QualityTarget target, Recipe recipe,
                                   VmafMeasurement model, long start) throws IOException, InterruptedException {
        var context = currentSession();
        if (!context.calibration().matchesTarget(target)) {
            return abstain(capture.id(), "INCOMPATIBLE_CALIBRATION", start);
        }
        var tools = context.tools();
        if (tools.ffmpegVersion().isEmpty() || tools.ffprobeVersion().isEmpty()) {
            return abstain(capture.id(), "TOOLS_UNAVAILABLE", start);
        }
        Integer order = context.chronology().get(capture.group());
        if (order == null) {
            return abstain(capture.id(), "UNKNOWN_CAPTURE_ORDER", start);
        }
        var info = new Ffprobe().inspect(capture.path());
        var details = info.details();
        if (details.isEmpty() || details.orElseThrow().colorTransferConflict().isPresent()) {
            return abstain(capture.id(), "PROFILE_UNAVAILABLE", start);
        }
        var request = new HistoryCrfPolicy.Request(digest, capture.group(), order, context.cutoff(), target, recipe,
                profile(info, details.orElseThrow()), tools.ffmpegVersion().orElseThrow(), tools.ffprobeVersion().orElseThrow(),
                model.modelName(), model.modelVersion());
        var votes = HistoryCrfPolicy.choose(context.calibration().matching(request,
                SealedCrfCalibration.audio(details.orElseThrow())), request);
        return new Decision(capture.id(), votes.crf(), votes.crf().isPresent() ? "ADVISED" : "INSUFFICIENT_GROUPS",
                votes.groups(), System.nanoTime() - start);
    }

    private static VideoProfile profile(VideoInfo info, VideoInfo.Details details) {
        return new VideoProfile(info.codec(), info.width(), info.height(), info.pixelFormat(), details.profile(),
                details.averageFrameRate().map(rate -> rate.stripTrailingZeros().toPlainString()).orElse(""),
                details.primaries(), details.transfer(), details.matrix(), details.range());
    }

    private static Decision abstain(String id, String reason, long start) {
        return new Decision(id, OptionalInt.empty(), reason, 0, System.nanoTime() - start);
    }

    private static Map<Path, HistoryHintManifest.Source> evaluationSources() throws IOException {
        if (evaluation == null) {
            evaluation = HistoryHintManifest.sources(path("evaluation"));
        }
        return evaluation;
    }

    private static Session currentSession() throws IOException, InterruptedException {
        if (session == null) {
            var chronology = HistoryHintManifest.captureOrder(path("chronology"));
            Instant cutoff = Instant.parse(required("cutoff"));
            var calibration = SealedCrfCalibration.load(path("state"), path("manifest"), chronology, cutoff);
            session = new Session(calibration, chronology, cutoff, new FfmpegToolsProbe().inspect());
        }
        return session;
    }

    private static Path path(String property) {
        return HistoryHintManifest.absolute(Path.of(required(property)));
    }

    private static String required(String property) {
        String value = System.getProperty(PROPERTY_PREFIX + property, "");
        if (value.isBlank()) {
            throw new IllegalArgumentException("The advised benchmark requires a sealed history");
        }
        return value;
    }

    private record Session(SealedCrfCalibration calibration, Map<String, Integer> chronology, Instant cutoff,
                           EncodingToolStatus tools) { }
}
