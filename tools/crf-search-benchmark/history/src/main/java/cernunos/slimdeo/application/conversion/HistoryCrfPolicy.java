// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import cernunos.slimdeo.application.history.AttemptHistory.Observation;
import cernunos.slimdeo.application.history.AttemptHistory.ProofPolicy;
import cernunos.slimdeo.application.history.AttemptHistory.VideoProfile;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recipe;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;

/** Chooses one conservative CRF vote per independent calibration group. */
final class HistoryCrfPolicy {
    private static final int MINIMUM_GROUPS = 2;
    private static final Comparator<Entry> EARLIEST = Comparator
            .comparing((Entry entry) -> entry.observation().recordedAt())
            .thenComparing(Entry::group)
            .thenComparing(entry -> entry.observation().sourceSha256())
            .thenComparingInt(entry -> entry.observation().group().crf());

    private HistoryCrfPolicy() { }

    record Entry(String group, int order, QualityTarget target, Recipe recipe, Observation observation) { }

    record Request(String sourceSha256, String group, int order, Instant cutoff, QualityTarget target, Recipe recipe,
                   VideoProfile profile, String ffmpeg, String ffprobe, String model, String modelVersion) { }

    record Vote(OptionalInt crf, int groups) { }

    static Vote choose(List<Entry> entries, Request request) {
        var groups = new HashMap<String, Integer>();
        var digests = new HashSet<String>();
        var ordered = entries.stream().filter(entry -> eligible(entry, request)).sorted(EARLIEST).toList();
        for (Entry entry : ordered) {
            Observation observation = entry.observation();
            if (!groups.containsKey(entry.group()) && digests.add(observation.sourceSha256())) {
                groups.put(entry.group(), observation.group().crf());
            }
        }
        var values = groups.values().stream().sorted().toList();
        var crf = values.size() < MINIMUM_GROUPS ? OptionalInt.empty()
                : OptionalInt.of(values.get((values.size() - 1) / 2));
        return new Vote(crf, values.size());
    }

    private static boolean eligible(Entry entry, Request request) {
        return entry.target() == request.target() && entry.recipe().equals(request.recipe())
                && independent(entry.group(), entry.order(), entry.observation(), request)
                && matchesObservation(entry.observation(), request);
    }

    static boolean independent(String group, int order, Observation observation, Request request) {
        return !group.equals(request.group()) && order < request.order()
                && !observation.sourceSha256().equals(request.sourceSha256())
                && observation.recordedAt().isBefore(request.cutoff());
    }

    static boolean matchesObservation(Observation observation, Request request) {
        var group = observation.group();
        return group.proofPolicy() == ProofPolicy.CHROMA_CHECKED && group.audioMode() == AudioMode.AUTO
                && group.source().equals(request.profile()) && matchesRecipe(observation, request.recipe())
                && matchesVersions(observation, request)
                && PublicationPolicy.assess(request.target(), observation.evidence()) == PublicationDecision.ELIGIBLE;
    }

    private static boolean matchesRecipe(Observation observation, Recipe recipe) {
        var group = observation.group();
        return recipe.id().filter(group.recipeId()::equals).isPresent()
                && recipe.preset().orElse(-1) == group.preset()
                && recipe.crfSettings().contains(group.crf());
    }

    private static boolean matchesVersions(Observation observation, Request request) {
        var group = observation.group();
        return group.ffmpegVersion().equals(request.ffmpeg()) && group.ffprobeVersion().equals(request.ffprobe())
                && group.modelName().equals(request.model()) && group.modelVersion().equals(request.modelVersion());
    }
}
