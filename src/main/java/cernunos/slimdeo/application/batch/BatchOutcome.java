// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.math.BigInteger;
import java.time.Duration;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;
import cernunos.slimdeo.application.batch.BatchSavings.ProfileKey;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.inspection.MediaDiagnostic;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.conversion.BatchRecipe;

/** Shared immutable outcome for both desktop result views and anonymous diagnostics. */
public record BatchOutcome(Summary overall, List<Profile> profiles, BatchProcessingTime processingTime,
                           Optional<Duration> wallElapsed) {
    public enum Outcome { SAVED, MISSING, REPLACED, UNAVAILABLE, UNVERIFIED, REJECTED, CONFLICT, FAILED, INCOMPLETE, BLOCKED }

    public record Summary(Map<Outcome, Integer> counts, BatchSavings.Summary savings, BatchQuality quality,
                          BigInteger retainedSourceBytes, int retainedSizeMeasured) {
        public Summary {
            counts = Map.copyOf(counts);
        }

        public int count(Outcome outcome) {
            return counts.getOrDefault(outcome, 0);
        }

        public int retainedSizeUnknown() {
            return savings.total() - savings.measured() - retainedSizeMeasured;
        }
    }

    public record Profile(Optional<String> codec, BatchSavings.Orientation orientation, Summary summary) {
    }

    public BatchOutcome {
        profiles = List.copyOf(profiles);
    }

    public int total() {
        return overall.savings().total();
    }

    public Map<Outcome, Integer> counts() {
        return overall.counts();
    }

    public int count(Outcome outcome) {
        return overall.count(outcome);
    }

    public BatchSavings savings() {
        return new BatchSavings(overall.savings(), profiles.stream()
                .map(profile -> new BatchSavings.Profile(profile.codec(), profile.orientation(), profile.summary().savings()))
                .toList());
    }

    static BatchOutcome from(BatchPlan plan, BatchRecipe defaults, List<Update> updates,
                             IntFunction<Optional<MediaDiagnostic>> descriptions) {
        var updatesByIndex = new HashMap<Integer, Update>();
        updates.forEach(update -> updatesByIndex.put(update.index(), update));
        var overall = new Accumulator();
        var profiles = new HashMap<ProfileKey, Accumulator>();
        for (int index = 0; index < plan.entries().size(); index++) {
            var entry = plan.entries().get(index);
            var update = entry.ready() ? updatesByIndex.get(index) : null;
            var target = entry.recipeOr(defaults).targetVmaf();
            var profile = ProfileKey.from(descriptions.apply(index));
            overall.add(entry, target, update);
            profiles.computeIfAbsent(profile, ignored -> new Accumulator()).add(entry, target, update);
        }
        var groups = profiles.entrySet().stream()
                .map(entry -> new Profile(entry.getKey().codec(), entry.getKey().orientation(), entry.getValue().summary()))
                .sorted(Comparator.comparing((Profile profile) -> profile.summary().savings().savedBytes()).reversed()
                        .thenComparing(profile -> profile.codec().orElse(null), Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Profile::orientation))
                .toList();
        return new BatchOutcome(overall.summary(), groups, BatchProcessingTime.from(updates), Optional.empty());
    }

    public static Outcome outcome(Update update) {
        return switch (update.state()) {
            case PUBLISHED -> update.outputStatus().map(status -> switch (status) {
                case MATCHES -> Outcome.SAVED;
                case MISSING -> Outcome.MISSING;
                case REPLACED -> Outcome.REPLACED;
                case UNAVAILABLE -> Outcome.UNAVAILABLE;
            }).orElse(Outcome.UNVERIFIED);
            case REJECTED -> Outcome.REJECTED;
            case CONFLICT -> Outcome.CONFLICT;
            case FAILED -> Outcome.FAILED;
            case RUNNING, INTERRUPTED, NOT_RUN -> Outcome.INCOMPLETE;
        };
    }

    private static final class Accumulator {
        private final EnumMap<Outcome, Integer> counts = new EnumMap<>(Outcome.class);
        private final BatchSavings.Accumulator storage = new BatchSavings.Accumulator();
        private final BatchQuality.Accumulator quality = new BatchQuality.Accumulator();
        private BigInteger retained = BigInteger.ZERO;
        private int retainedMeasured;

        void add(BatchPlan.Entry entry, int target, Update update) {
            var status = !entry.ready() ? Outcome.BLOCKED : update == null ? Outcome.INCOMPLETE : outcome(update);
            counts.merge(status, 1, Integer::sum);
            quality.add(target, update != null && update.state() == State.PUBLISHED,
                    update == null ? Optional.empty() : update.result());
            if (!storage.add(update)) {
                entry.sourceIdentity().filter(identity -> identity.sizeBytes() >= 0).ifPresent(identity -> {
                    retained = retained.add(BigInteger.valueOf(identity.sizeBytes()));
                    retainedMeasured++;
                });
            }
        }

        Summary summary() {
            return new Summary(counts, storage.summary(), quality.summary(), retained, retainedMeasured);
        }
    }
}
