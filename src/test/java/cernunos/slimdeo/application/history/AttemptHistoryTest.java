// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.history;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import cernunos.slimdeo.application.history.AttemptHistory.Journal;
import cernunos.slimdeo.application.history.AttemptHistory.Observation;
import cernunos.slimdeo.application.history.AttemptHistory.ProofPolicy;
import cernunos.slimdeo.application.history.AttemptHistory.RecipeGroup;
import cernunos.slimdeo.application.history.AttemptHistory.VideoProfile;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AttemptHistoryTest {
    private static final VideoProfile PROFILE = new VideoProfile("h264", 1920, 1080, "yuv420p",
            "High", "50", "bt709", "bt709", "bt709", "tv");
    private static final RecipeGroup RECIPE = recipe("svt-av1-420-lp4-v1", 32, "8.1.4", "vmaf_v0.6.1", AudioMode.COPY);

    @Test
    void showsTheColdStartAndRetainsTheCountOfExcludedEntries() {
        var empty = AttemptHistory.summarize(new Journal(List.of(), 3));

        for (int target : List.of(95, 97, 99)) {
            var report = empty.forTarget(target);
            assertTrue(report.summaries().isEmpty());
            assertEquals(3, report.ignoredAttempts());
            assertEquals(0, report.duplicateAttempts());
        }
    }

    @Test
    void recalculatesEachThresholdWithThePublicationPolicyAndUsesOnlyEligibleGains() {
        var snapshot = AttemptHistory.summarize(new Journal(List.of(
                observation("first", 1, RECIPE, "96.99999", 600, passedChecks()),
                observation("second", 1, RECIPE, "98.2", 800, passedChecks()),
                observation("same-size", 1, RECIPE, "100", 1000, passedChecks()),
                observation("wrong-tracks", 1, RECIPE, "100", 300, Map.of(MediaCheck.TRACKS, CheckResult.FAILED))), 0));

        var at95 = snapshot.forTarget(95).summaries().getFirst();
        assertEquals(4, at95.testedSources());
        assertEquals(2, at95.eligibleSources());
        assertEquals(Optional.of(new BigDecimal("30")), at95.medianSizeGainPercent());
        var at97 = snapshot.forTarget(97).summaries().getFirst();
        assertEquals(1, at97.eligibleSources());
        assertEquals(Optional.of(new BigDecimal("20")), at97.medianSizeGainPercent());
        var at99 = snapshot.forTarget(99).summaries().getFirst();
        assertEquals(0, at99.eligibleSources());
        assertTrue(at99.medianSizeGainPercent().isEmpty());
    }

    @Test
    void countsEverySourceOncePerRecipeAndKeepsTheEarliestObservation() {
        var otherCrf = recipe(RECIPE.recipeId(), 26, RECIPE.ffmpegVersion(), RECIPE.modelVersion(), RECIPE.audioMode());
        var report = AttemptHistory.summarize(new Journal(List.of(
                observation("same-file", 2, RECIPE, "99", 450, passedChecks()),
                observation("same-file", 1, RECIPE, "94", 460, passedChecks()),
                observation("same-file", 3, otherCrf, "97", 550, passedChecks())), 4)).forTarget(95);

        assertEquals(1, report.duplicateAttempts());
        assertEquals(4, report.ignoredAttempts());
        assertEquals(List.of(1, 0), report.summaries().stream().map(AttemptHistory.Summary::eligibleSources).toList());
        assertEquals(List.of(1, 1), report.summaries().stream().map(AttemptHistory.Summary::testedSources).toList());
    }

    @Test
    void keepsEncoderAudioVersionAndModelCohortsSeparate() {
        var recipes = List.of(RECIPE,
                recipe("libaom-av1-422-uhd-v1", 32, "8.1.4", "vmaf_v0.6.1", AudioMode.COPY),
                recipe(RECIPE.recipeId(), 32, "8.2", "vmaf_v0.6.1", AudioMode.COPY),
                recipe(RECIPE.recipeId(), 32, "8.1.4", "vmaf_v0.7", AudioMode.COPY),
                recipe(RECIPE.recipeId(), 32, "8.1.4", "vmaf_v0.6.1", AudioMode.FLAC));
        var entries = recipes.stream().map(recipe -> observation("same-source", 1, recipe, "97", 900, passedChecks())).toList();

        var report = AttemptHistory.summarize(new Journal(entries, 0)).forTarget(95);

        assertEquals(0, report.duplicateAttempts());
        assertEquals(5, report.summaries().size());
        assertTrue(report.summaries().stream().allMatch(summary -> summary.eligibleSources() == 1));
    }

    @Test
    void reassessesHistoricalAndChromaCheckedAttemptsWithoutMixingTheirCohorts() {
        var historical = observation("same-source", 1, RECIPE, "98", 600, passedChecks());
        var strictRecipe = new RecipeGroup(PROFILE, RECIPE.recipeId(), RECIPE.crf(), RECIPE.preset(),
                RECIPE.ffmpegVersion(), RECIPE.ffprobeVersion(), RECIPE.modelName(), RECIPE.modelVersion(),
                RECIPE.audioMode(), ProofPolicy.CHROMA_CHECKED);
        var measured = historical.evidence().measurement();
        var lowChroma = new ChromaMeasurement(30, new BigDecimal("19.75"), new BigDecimal("37.5"));
        var strict = new Observation(historical.sourceSha256(), Instant.EPOCH.plusSeconds(2), strictRecipe,
                new PublicationEvidence(1000, 600, measured, passedChecks(), Optional.empty(),
                        OptionalLong.of(30), Optional.of(lowChroma)));

        var report = AttemptHistory.summarize(new Journal(List.of(historical, strict), 0)).forTarget(97);

        assertEquals(0, report.duplicateAttempts());
        assertEquals(List.of(ProofPolicy.HISTORICAL, ProofPolicy.CHROMA_CHECKED), report.summaries().stream()
                .map(summary -> summary.group().proofPolicy()).toList());
        assertEquals(List.of(1, 0), report.summaries().stream().map(AttemptHistory.Summary::eligibleSources).toList());
    }

    private static RecipeGroup recipe(String recipe, int crf, String ffmpeg, String model, AudioMode audio) {
        return new RecipeGroup(PROFILE, recipe, crf, 8, ffmpeg, "8.1.4", "vmaf", model, audio);
    }

    private static Observation observation(String source, long seconds, RecipeGroup group, String score,
                                           long candidateBytes, Map<MediaCheck, CheckResult> checks) {
        var measure = new VmafMeasurement(group.modelName(), group.modelVersion(), new BigDecimal(score),
                Coverage.FULL_FILE, OptionalLong.of(30));
        return new Observation(source, Instant.EPOCH.plusSeconds(seconds), group,
                new PublicationEvidence(1000, candidateBytes, Optional.of(measure), checks));
    }

    private static Map<MediaCheck, CheckResult> passedChecks() {
        var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
        for (MediaCheck check : MediaCheck.values()) {
            checks.put(check, CheckResult.PASSED);
        }
        return checks;
    }
}
