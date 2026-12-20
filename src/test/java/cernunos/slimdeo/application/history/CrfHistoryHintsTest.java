// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.history;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recipe;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.history.AttemptHistory.Observation;
import cernunos.slimdeo.application.history.AttemptHistory.ProofPolicy;
import cernunos.slimdeo.application.history.AttemptHistory.RecipeGroup;
import cernunos.slimdeo.application.history.AttemptHistory.VideoProfile;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CrfHistoryHintsTest {
    private static final String ENCODER = "svt-av1-420-lp2-encoded-presentation-v2-pixel";
    private static final EncodingToolStatus TOOLS = new EncodingToolStatus(
            Optional.of("8.1.4"), Optional.of("8.1.4"), true, true);
    private static final Recipe RECIPE = new Recipe(OptionalInt.of(6), Optional.of(ENCODER), List.of(20, 17, 15));

    @Test
    void suggestsTheSmallestVerifiedCandidateForAComparableDifferentVideo() {
        var next = hintFor("next", 95);
        assertEquals(OptionalInt.empty(), next.suggest(List.of()));
        assertEquals(OptionalInt.of(12), next.suggest(List.of(
                attempt("previous", 15, "94.287831", 101_414_852),
                attempt("previous", 10, "97", 146_000_000),
                attempt("previous", 12, "95.1", 125_000_000),
                attempt("previous", 13, "94.962421", 122_076_827))));
    }

    @Test
    void sourceVotesAreDeduplicatedAndHintsDoNotCrossIncompatibleEvidence() {
        var next = hintFor("next", 97);
        assertEquals(OptionalInt.empty(), next.suggest(List.of(
                attempt("next", 12, "98", 122_000_000),
                attempt("previous", 11, "96.999999", 130_000_000),
                attempt("larger", 10, "98", 181_000_000),
                attempt("old-tools", 9, "98", 110_000_000, "8.0.0", ProofPolicy.CHROMA_CHECKED),
                attempt("old-proof", 8, "98", 105_000_000, "8.1.4", ProofPolicy.HISTORICAL))));
        assertEquals(OptionalInt.of(12), next.suggest(List.of(
                attempt("prior-a", 11, "99", 136_000_000),
                attempt("prior-a", 12, "98", 127_000_000),
                attempt("prior-a", 12, "98", 127_000_000),
                attempt("prior-b", 16, "98", 120_000_000),
                attempt("prior-c", 10, "98", 120_000_000))));
    }

    private static CrfHistoryHints hintFor(String digest, int target) {
        var details = new VideoInfo.Details("Main", Optional.of(new BigDecimal("59.71")), "progressive",
                "bt709", "iec61966-2-1", "bt709", "tv", "1:1",
                new VideoInfo.DisplayData(List.of(), OptionalInt.of(-90), List.of()), List.of(), 0);
        var source = new VideoInfo("hevc", 3840, 2160, "yuv420p", Optional.of(Duration.ofSeconds(22)),
                178_423_106, Optional.of(details));
        var approved = new BatchRecipe(target, AudioMode.AUTO, VideoTreatment.PRESERVE);
        return CrfHistoryHints.forSource(source, digest, RECIPE, approved, TOOLS).orElseThrow();
    }

    private static Observation attempt(String digest, int crf, String score, long bytes) {
        return attempt(digest, crf, score, bytes, "8.1.4", ProofPolicy.CHROMA_CHECKED);
    }

    private static Observation attempt(String digest, int crf, String score, long bytes,
                                       String ffmpeg, ProofPolicy policy) {
        var profile = new VideoProfile("hevc", 3840, 2160, "yuv420p", "Main", "59.48",
                "bt709", "iec61966-2-1", "bt709", "tv");
        var group = new RecipeGroup(profile, ENCODER, crf, 6, ffmpeg, "8.1.4", "vmaf", "vmaf_v0.6.1",
                AudioMode.AUTO, policy);
        var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
        for (var check : MediaCheck.values()) {
            checks.put(check, CheckResult.PASSED);
        }
        var frames = OptionalLong.of(1309);
        var quality = new VmafMeasurement("vmaf", "vmaf_v0.6.1", new BigDecimal(score), Coverage.FULL_FILE, frames);
        var chroma = new ChromaMeasurement(1309, BigDecimal.valueOf(40), BigDecimal.valueOf(40));
        var evidence = new PublicationEvidence(178_423_106, bytes, Optional.of(quality), checks,
                Optional.empty(), frames, Optional.of(chroma));
        return new Observation(digest, Instant.EPOCH, group, evidence);
    }
}
