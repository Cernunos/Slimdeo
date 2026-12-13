// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.history;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;

/** Describes verified attempts without taking part in encoder settings selection. */
public final class AttemptHistory {
    private AttemptHistory() {
    }

    public record VideoProfile(String codec, int width, int height, String pixelFormat, String profile,
                               String frameRate, String primaries, String transfer, String matrix, String range) { }

    public enum ProofPolicy {
        HISTORICAL,
        CHROMA_CHECKED;

        public PublicationDecision assess(QualityTarget target, PublicationEvidence evidence) {
            return switch (this) {
                case HISTORICAL -> PublicationPolicy.assessHistorical(target, evidence);
                case CHROMA_CHECKED -> PublicationPolicy.assess(target, evidence);
            };
        }
    }

    public record RecipeGroup(VideoProfile source, String recipeId, int crf, int preset, String ffmpegVersion,
                              String ffprobeVersion, String modelName, String modelVersion, AudioMode audioMode,
                              ProofPolicy proofPolicy) {
        public RecipeGroup {
            Objects.requireNonNull(proofPolicy, "proofPolicy");
        }

        public RecipeGroup(VideoProfile source, String recipeId, int crf, int preset, String ffmpegVersion,
                           String ffprobeVersion, String modelName, String modelVersion, AudioMode audioMode) {
            this(source, recipeId, crf, preset, ffmpegVersion, ffprobeVersion, modelName, modelVersion, audioMode,
                    ProofPolicy.HISTORICAL);
        }
    }

    public record Observation(String sourceSha256, Instant recordedAt, RecipeGroup group, PublicationEvidence evidence) { }

    public record Journal(List<Observation> observations, long ignoredAttempts) {
        public Journal {
            observations = List.copyOf(observations);
        }
    }

    public record Summary(RecipeGroup group, int testedSources, int eligibleSources,
                          Optional<BigDecimal> medianSizeGainPercent) { }

    public record Report(List<Summary> summaries, long ignoredAttempts, long duplicateAttempts) {
        public Report {
            summaries = List.copyOf(summaries);
        }
    }

    public record Snapshot(Map<QualityTarget, Report> reports) {
        public Snapshot {
            reports = Map.copyOf(reports);
        }

        public Report forTarget(int targetVmaf) {
            return reports.get(QualityTarget.forPoints(targetVmaf));
        }
    }

    private static final Comparator<VideoProfile> SOURCE_ORDER = Comparator.comparing(VideoProfile::codec)
            .thenComparingInt(VideoProfile::width)
            .thenComparingInt(VideoProfile::height)
            .thenComparing(VideoProfile::pixelFormat)
            .thenComparing(VideoProfile::profile)
            .thenComparing(VideoProfile::frameRate)
            .thenComparing(VideoProfile::primaries)
            .thenComparing(VideoProfile::transfer)
            .thenComparing(VideoProfile::matrix)
            .thenComparing(VideoProfile::range);

    private static final Comparator<RecipeGroup> GROUP_ORDER = Comparator.comparing(RecipeGroup::source, SOURCE_ORDER)
            .thenComparing(RecipeGroup::recipeId)
            .thenComparingInt(RecipeGroup::crf)
            .thenComparingInt(RecipeGroup::preset)
            .thenComparing(RecipeGroup::ffmpegVersion)
            .thenComparing(RecipeGroup::ffprobeVersion)
            .thenComparing(RecipeGroup::modelName)
            .thenComparing(RecipeGroup::modelVersion)
            .thenComparing(RecipeGroup::audioMode)
            .thenComparing(RecipeGroup::proofPolicy);

    public static Snapshot summarize(Journal journal) {
        var groups = new HashMap<RecipeGroup, Map<String, Observation>>();
        for (Observation observation : journal.observations()) {
            groups.computeIfAbsent(observation.group(), group -> new HashMap<>())
                    .merge(observation.sourceSha256(), observation, AttemptHistory::earlier);
        }
        var orderedGroups = groups.keySet().stream().sorted(GROUP_ORDER).toList();
        long distinct = groups.values().stream().mapToLong(Map::size).sum();
        long duplicates = journal.observations().size() - distinct;

        var reports = new EnumMap<QualityTarget, Report>(QualityTarget.class);
        for (QualityTarget target : QualityTarget.values()) {
            var summaries = new ArrayList<Summary>(orderedGroups.size());
            for (RecipeGroup group : orderedGroups) {
                var sources = groups.get(group);
                var gains = sources.values().stream().map(Observation::evidence)
                        .filter(evidence -> group.proofPolicy().assess(target, evidence) == PublicationDecision.ELIGIBLE)
                        .map(AttemptHistory::sizeGainPercent).sorted().toList();
                summaries.add(new Summary(group, sources.size(), gains.size(), median(gains)));
            }
            reports.put(target, new Report(summaries, journal.ignoredAttempts(), duplicates));
        }
        return new Snapshot(reports);
    }

    private static Observation earlier(Observation first, Observation second) {
        // A successful retry must not replace the first observation of the same source and settings.
        return second.recordedAt().isBefore(first.recordedAt()) ? second : first;
    }

    private static BigDecimal sizeGainPercent(PublicationEvidence evidence) {
        return BigDecimal.valueOf(evidence.sourceBytes() - evidence.candidateBytes()).movePointRight(2)
                .divide(BigDecimal.valueOf(evidence.sourceBytes()), MathContext.DECIMAL128);
    }

    private static Optional<BigDecimal> median(List<BigDecimal> values) {
        if (values.isEmpty()) {
            return Optional.empty();
        }
        int middle = values.size() / 2;
        if (values.size() % 2 != 0) {
            return Optional.of(values.get(middle));
        }
        return Optional.of(values.get(middle - 1).add(values.get(middle)).divide(BigDecimal.TWO));
    }
}
