// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.history;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BinaryOperator;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recipe;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.history.AttemptHistory.Observation;
import cernunos.slimdeo.application.history.AttemptHistory.ProofPolicy;
import cernunos.slimdeo.application.history.AttemptHistory.RecipeGroup;
import cernunos.slimdeo.application.history.AttemptHistory.VideoProfile;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;

/** Comparable, verified local measurements can suggest a starting point for a different source. */
public record CrfHistoryHints(VideoProfile source, String sourceDigest, String encoder, int preset,
                              String ffmpeg, String ffprobe, AudioMode audio, QualityTarget target) {
    private static final String VMAF_MODEL = "vmaf_v0.6.1";
    private static final double MAX_RELATIVE_FRAME_RATE_DELTA = 0.02;
    private static final Comparator<Observation> COMPACT_FIRST = Comparator
            .comparingLong((Observation value) -> value.evidence().candidateBytes())
            .thenComparingInt(value -> value.group().crf())
            .thenComparing(Observation::recordedAt);

    public static Optional<CrfHistoryHints> forSource(VideoInfo source, String digest, Recipe encoder,
                                                     BatchRecipe approved, EncodingToolStatus tools) {
        if (source.details().isEmpty() || encoder.id().isEmpty() || encoder.preset().isEmpty()
                || tools.ffmpegVersion().isEmpty() || tools.ffprobeVersion().isEmpty()
                || approved.videoTreatment().lut().isPresent()) {
            return Optional.empty();
        }
        var details = source.details().orElseThrow();
        var profile = new VideoProfile(source.codec(), source.width(), source.height(), source.pixelFormat(),
                details.profile(), details.averageFrameRate().map(rate -> rate.stripTrailingZeros().toPlainString()).orElse(""),
                details.primaries(), details.transfer(), details.matrix(), details.range());
        return Optional.of(new CrfHistoryHints(profile, digest, encoder.id().orElseThrow(),
                encoder.preset().orElseThrow(), tools.ffmpegVersion().orElseThrow(), tools.ffprobeVersion().orElseThrow(),
                approved.audioMode(), QualityTarget.forPoints(approved.targetVmaf())));
    }

    public OptionalInt suggest(List<Observation> observations) {
        var bestBySource = new HashMap<String, Observation>();
        for (var observation : observations) {
            if (!sourceDigest.equals(observation.sourceSha256()) && comparable(observation.group())
                    && PublicationPolicy.assess(target, observation.evidence()) == PublicationDecision.ELIGIBLE) {
                bestBySource.merge(observation.sourceSha256(), observation, BinaryOperator.minBy(COMPACT_FIRST));
            }
        }
        int[] votes = bestBySource.values().stream().mapToInt(value -> value.group().crf()).sorted().toArray();
        return votes.length == 0 ? OptionalInt.empty() : OptionalInt.of(votes[(votes.length - 1) / 2]);
    }

    private boolean comparable(RecipeGroup group) {
        return group.proofPolicy() == ProofPolicy.CHROMA_CHECKED && encoder.equals(group.recipeId())
                && preset == group.preset() && ffmpeg.equals(group.ffmpegVersion())
                && ffprobe.equals(group.ffprobeVersion()) && audio == group.audioMode()
                && "vmaf".equals(group.modelName()) && VMAF_MODEL.equals(group.modelVersion())
                && group.crf() >= 1 && group.crf() <= 63 && similarVideo(group.source());
    }

    private boolean similarVideo(VideoProfile previous) {
        return source.codec().equals(previous.codec()) && source.width() == previous.width()
                && source.height() == previous.height() && source.pixelFormat().equals(previous.pixelFormat())
                && source.profile().equals(previous.profile()) && source.primaries().equals(previous.primaries())
                && source.transfer().equals(previous.transfer()) && source.matrix().equals(previous.matrix())
                && source.range().equals(previous.range()) && similarFrameRate(previous.frameRate());
    }

    private boolean similarFrameRate(String previous) {
        try {
            double before = Double.parseDouble(previous);
            double current = Double.parseDouble(source.frameRate());
            double tolerance = Math.min(1, Math.min(before, current) * MAX_RELATIVE_FRAME_RATE_DELTA);
            return tolerance > 0 && Math.abs(before - current) <= tolerance;
        } catch (NumberFormatException unavailable) {
            return false;
        }
    }
}
