// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import cernunos.slimdeo.application.conversion.HistoryCrfPolicy.Entry;
import cernunos.slimdeo.application.conversion.HistoryCrfPolicy.Request;
import cernunos.slimdeo.application.conversion.HistoryCrfPolicy.Vote;
import cernunos.slimdeo.application.history.AttemptHistory.Observation;
import cernunos.slimdeo.application.history.AttemptHistory.ProofPolicy;
import cernunos.slimdeo.application.history.AttemptHistory.RecipeGroup;
import cernunos.slimdeo.application.history.AttemptHistory.VideoProfile;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

/** Executable contract for selecting advice from already verified historical candidates. */
public final class HistoryCrfPolicyTest {
    private static final VideoProfile PROFILE =
            new VideoProfile("h264", 160, 96, "yuv420p", "High", "24", "bt709", "bt709", "bt709", "tv");
    private static final String RECIPE_ID = "svt-av1-420-lp4-v1";
    private static final int PRESET = 8;
    private static final Optional<String> RECIPE_NAME = Optional.of(RECIPE_ID);
    private static final List<Integer> GRID = List.of(38, 32, 26, 20, 14);
    private static final Av1Encoder.Recipe RECIPE = new Av1Encoder.Recipe(OptionalInt.of(PRESET), RECIPE_NAME, GRID);
    private static final Instant CUTOFF = Instant.parse("2026-01-08T12:00:00Z");
    private static final Instant OLDER = CUTOFF.minusSeconds(30);
    private static final Instant EARLIEST = OLDER.minusSeconds(10);
    private static final String REQUEST_DIGEST = "a".repeat(64);
    private static final String FIRST_DIGEST = "b".repeat(64);
    private static final String SECOND_DIGEST = "c".repeat(64);
    private static final String FFMPEG = "native-ffmpeg-1";
    private static final String FFPROBE = "native-ffprobe-1";
    private static final String MODEL = "vmaf";
    private static final String MODEL_VERSION = "vmaf_v0.6.1";
    private static final Request REQUEST =
            new Request(REQUEST_DIGEST, "validation", 8, CUTOFF, QualityTarget.VMAF_95,
                    RECIPE, PROFILE, FFMPEG, FFPROBE, MODEL, MODEL_VERSION);
    private static final Entry FIRST = observed("first", 1, FIRST_DIGEST, 32, EARLIEST);
    private static final Entry SECOND = observed("second", 2, SECOND_DIGEST, 26, OLDER);

    private HistoryCrfPolicyTest() { }

    public static void main(String[] args) {
        usesTheEarliestEligibleVotePerCaptureGroup();
        requiresEarlierIndependentObservations();
        comparesTheCompleteEncodingContext();
        requiresFullPublicationProofAtTheSameTarget();
    }

    private static void usesTheEarliestEligibleVotePerCaptureGroup() {
        var retry = observed("second", 2, SECOND_DIGEST, 14, OLDER.plusSeconds(5));
        var related = observed("second", 2, "d".repeat(64), 38, OLDER.plusSeconds(10));
        requireVote("median-low over two independent groups", 2, OptionalInt.of(26),
                List.of(related, retry, FIRST, SECOND));
        var insufficient = observed("second", 2, SECOND_DIGEST, 14, EARLIEST);
        var failed = withEvidence(insufficient, evidence(94, 700, Coverage.FULL_FILE, 24, 21));
        requireVote("the first eligible proof votes for the group", 2, OptionalInt.of(26),
                List.of(FIRST, failed, SECOND));
        requireVote("one capture group", 1, OptionalInt.empty(), List.of(SECOND, related, retry));
        requireVote("empty journal", 0, OptionalInt.empty(), List.of());
        var duplicate = observed("renamed", 3, FIRST_DIGEST, 38, OLDER);
        omit("one source cannot vote twice under different group labels", duplicate);
    }

    private static void requiresEarlierIndependentObservations() {
        omit("timestamp equal to cutoff", observed("second", 2, SECOND_DIGEST, 26, CUTOFF));
        omit("timestamp after cutoff", observed("second", 2, SECOND_DIGEST, 26, CUTOFF.plusNanos(1)));
        omit("capture order equal to the evaluation", observed("second", 8, SECOND_DIGEST, 26, OLDER));
        omit("future capture order", observed("second", 9, SECOND_DIGEST, 26, OLDER));
        omit("related capture group even with earlier order", observed("validation", 2, SECOND_DIGEST, 26, OLDER));
        omit("the evaluated source under another group", observed("second", 2, REQUEST_DIGEST, 26, OLDER));
    }

    private static void comparesTheCompleteEncodingContext() {
        var differentGrid = new Av1Encoder.Recipe(OptionalInt.of(PRESET), RECIPE_NAME, List.of(38, 32, 26, 14));
        omit("different CRF grid despite equal recipe ID", withRecipe(SECOND, differentGrid));
        omit("different versioned recipe", withRecipe(SECOND,
                new Av1Encoder.Recipe(OptionalInt.of(PRESET), Optional.of("svt-av1-420-lp4-v2"), GRID)));
        omit("different preset", withRecipe(SECOND,
                new Av1Encoder.Recipe(OptionalInt.of(9), RECIPE_NAME, GRID)));
        omit("different journal recipe", withGroup(SECOND, new RecipeGroup(PROFILE, "svt-av1-420-lp4-v2", 26,
                PRESET, FFMPEG, FFPROBE, MODEL, MODEL_VERSION, AudioMode.AUTO, ProofPolicy.CHROMA_CHECKED)));
        omit("different journal preset", withGroup(SECOND, new RecipeGroup(PROFILE, RECIPE_ID, 26,
                9, FFMPEG, FFPROBE, MODEL, MODEL_VERSION, AudioMode.AUTO, ProofPolicy.CHROMA_CHECKED)));
        omit("CRF outside the grid", observed("second", 2, SECOND_DIGEST, 29, OLDER));
        var differentProfile =
                new VideoProfile("hevc", 160, 96, "yuv420p", "Main", "24", "bt709", "bt709", "bt709", "tv");
        omit("different decoded profile", withGroup(SECOND, new RecipeGroup(differentProfile, RECIPE_ID, 26,
                PRESET, FFMPEG, FFPROBE, MODEL, MODEL_VERSION, AudioMode.AUTO, ProofPolicy.CHROMA_CHECKED)));
        omit("different FFmpeg", withGroup(SECOND, group(26, "other-ffmpeg", FFPROBE, MODEL, MODEL_VERSION,
                AudioMode.AUTO, ProofPolicy.CHROMA_CHECKED)));
        omit("different ffprobe", withGroup(SECOND, group(26, FFMPEG, "other-ffprobe", MODEL, MODEL_VERSION,
                AudioMode.AUTO, ProofPolicy.CHROMA_CHECKED)));
        omit("different VMAF version", withGroup(SECOND, group(26, FFMPEG, FFPROBE, MODEL, "other-model-version",
                AudioMode.AUTO, ProofPolicy.CHROMA_CHECKED)));
        omit("different VMAF model", withGroup(SECOND, group(26, FFMPEG, FFPROBE, "other-model", MODEL_VERSION,
                AudioMode.AUTO, ProofPolicy.CHROMA_CHECKED)));
        omit("different audio recipe", withGroup(SECOND, group(26, FFMPEG, FFPROBE, MODEL, MODEL_VERSION,
                AudioMode.COPY, ProofPolicy.CHROMA_CHECKED)));
    }

    private static void requiresFullPublicationProofAtTheSameTarget() {
        omit("different calibration target", new Entry(SECOND.group(), SECOND.order(), QualityTarget.VMAF_97,
                SECOND.recipe(), SECOND.observation()));
        omit("legacy verification policy", withGroup(SECOND, group(26, FFMPEG, FFPROBE, MODEL, MODEL_VERSION,
                AudioMode.AUTO, ProofPolicy.HISTORICAL)));
        omit("VMAF below the target", withEvidence(SECOND, evidence(94, 700, Coverage.FULL_FILE, 24, 21)));
        omit("no size gain", withEvidence(SECOND, evidence(97, 1000, Coverage.FULL_FILE, 24, 21)));
        omit("only excerpts were verified", withEvidence(SECOND, evidence(97, 700, Coverage.EXCERPTS, 24, 21)));
        omit("incomplete frame coverage", withEvidence(SECOND, evidence(97, 700, Coverage.FULL_FILE, 23, 21)));
        omit("chroma below the threshold", withEvidence(SECOND, evidence(97, 700, Coverage.FULL_FILE, 24, 19)));
        requireVote("score and chroma equality at the thresholds", 2, OptionalInt.of(26),
                List.of(FIRST, withEvidence(SECOND, evidence(95, 700, Coverage.FULL_FILE, 24, 20))));
    }

    private static void omit(String description, Entry candidate) {
        requireVote(description, 1, OptionalInt.empty(), List.of(FIRST, candidate));
    }

    private static void requireVote(String description, int groups, OptionalInt crf, List<Entry> candidates) {
        var expected = new Vote(crf, groups);
        var actual = HistoryCrfPolicy.choose(candidates, REQUEST);
        if (!expected.equals(actual)) {
            throw new AssertionError(description + ": expected " + expected + ", got " + actual);
        }
    }

    private static Entry observed(String group, int order, String sourceDigest, int crf, Instant instant) {
        var recipeGroup = group(crf, FFMPEG, FFPROBE, MODEL, MODEL_VERSION, AudioMode.AUTO, ProofPolicy.CHROMA_CHECKED);
        return new Entry(group, order, QualityTarget.VMAF_95, RECIPE,
                new Observation(sourceDigest, instant, recipeGroup, evidence(97, 700, Coverage.FULL_FILE, 24, 21)));
    }

    private static RecipeGroup group(int crf, String ffmpeg, String ffprobe, String model, String modelVersion,
                                     AudioMode audio, ProofPolicy policy) {
        return new RecipeGroup(PROFILE, RECIPE_ID, crf, PRESET, ffmpeg, ffprobe, model, modelVersion, audio, policy);
    }

    private static Entry withRecipe(Entry entry, Av1Encoder.Recipe recipe) {
        return new Entry(entry.group(), entry.order(), entry.target(), recipe, entry.observation());
    }

    private static Entry withGroup(Entry entry, RecipeGroup group) {
        var observation = entry.observation();
        return new Entry(entry.group(), entry.order(), entry.target(), entry.recipe(),
                new Observation(observation.sourceSha256(), observation.recordedAt(), group, observation.evidence()));
    }

    private static Entry withEvidence(Entry entry, PublicationEvidence evidence) {
        var observation = entry.observation();
        return new Entry(entry.group(), entry.order(), entry.target(), entry.recipe(),
                new Observation(observation.sourceSha256(), observation.recordedAt(), observation.group(), evidence));
    }

    private static PublicationEvidence evidence(int score, long bytes, Coverage coverage, int vmafFrames, int chromaDb) {
        var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
        for (var check : MediaCheck.values()) {
            checks.put(check, CheckResult.PASSED);
        }
        var quality = new VmafMeasurement(MODEL, MODEL_VERSION, BigDecimal.valueOf(score), coverage,
                OptionalLong.of(vmafFrames));
        var chroma = new ChromaMeasurement(24, BigDecimal.valueOf(chromaDb), BigDecimal.valueOf(chromaDb));
        return new PublicationEvidence(1000, bytes, Optional.of(quality), checks, Optional.empty(),
                OptionalLong.of(24), Optional.of(chroma));
    }
}
