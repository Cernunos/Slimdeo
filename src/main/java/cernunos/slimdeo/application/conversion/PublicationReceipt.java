// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.regex.Pattern;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

/** The full-file eligibility evidence stored with a result, independently of output availability. */
public record PublicationReceipt(String modelName, String modelVersion, Coverage coverage, long expectedFrames,
                                 long measuredFrames, Map<MediaCheck, CheckResult> mediaChecks, Recipe recipe) {
    public static final int SCHEMA_VERSION = 1;
    public static final String POLICY_ID = "full-file-vmaf-chroma-v1";

    // Keep the interpretation of saved version 1 receipts independent of future gate changes.
    private static final Set<MediaCheck> REQUIRED_CHECKS = Set.of(MediaCheck.READABILITY, MediaCheck.DIMENSIONS,
            MediaCheck.TIMELINE, MediaCheck.COLOR, MediaCheck.TRACKS);
    private static final BigDecimal REQUIRED_CHROMA_PSNR = BigDecimal.valueOf(20);
    private static final Pattern MODEL_VERSION = Pattern.compile("(?:vmaf_v)?[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}");

    public PublicationReceipt {
        Objects.requireNonNull(recipe);
        if (!isRecordedModel(modelName, modelVersion) || coverage != Coverage.FULL_FILE
                || expectedFrames <= 0 || measuredFrames != expectedFrames) {
            throw new IllegalArgumentException("Expected a complete full-file VMAF measurement");
        }
        mediaChecks = Map.copyOf(mediaChecks);
        if (!mediaChecks.keySet().containsAll(REQUIRED_CHECKS)
                || mediaChecks.containsValue(CheckResult.FAILED) || mediaChecks.containsValue(CheckResult.NOT_VERIFIED)) {
            throw new IllegalArgumentException("Expected passing media checks");
        }
    }

    static Optional<PublicationReceipt> fromEligible(PublicationEvidence evidence, Av1Encoder.Recipe encoder,
                                                     AudioMode audio, boolean lutApplied) {
        var measurement = evidence.measurement().orElseThrow();
        if (!isRecordedModel(measurement.modelName(), measurement.modelVersion())) {
            return Optional.empty();
        }
        return Optional.of(new PublicationReceipt(measurement.modelName(), measurement.modelVersion(),
                measurement.coverage(), evidence.expectedFrameCount().orElseThrow(), measurement.frameCount().orElseThrow(),
                evidence.mediaChecks(), new Recipe(audio, lutApplied, encoder.id().filter(Recipe::qualified), encoder.preset())));
    }

    boolean matchesChroma(ChromaReport chroma) {
        return chroma.frameCount() == expectedFrames && chroma.meetsMinimum()
                && chroma.minimumRequiredPsnr().compareTo(REQUIRED_CHROMA_PSNR) == 0;
    }

    private static boolean isRecordedModel(String name, String version) {
        return "vmaf".equals(name) && MODEL_VERSION.matcher(version).matches();
    }

    /** Effective audio and rendering choices, with the qualified native recipe identifier when available. */
    public record Recipe(AudioMode audioMode, boolean lutApplied, Optional<String> encoderRecipeId, OptionalInt preset) {
        private static final Pattern QUALIFIED_ENCODER_RECIPE = Pattern.compile(
                "libaom-av1-422(?:-uhd)?-v1|svt-av1-420-lp[24](?:-demux-clock)?"
                        + "(?:-encoded-presentation)?-v1(?:-pixel|-fractional)?"
                        + "|svt-av1-420-lp2(?:-demux-clock)?-encoded-presentation-v2-pixel");

        public Recipe {
            Objects.requireNonNull(audioMode);
            if (encoderRecipeId.filter(value -> !qualified(value)).isPresent()
                    || preset.isPresent() && (preset.getAsInt() < 0 || preset.getAsInt() > 63)) {
                throw new IllegalArgumentException("Invalid encoder recipe");
            }
        }

        static boolean qualified(String value) {
            return QUALIFIED_ENCODER_RECIPE.matcher(value).matches() || Av1Encoder.Recovery.Kind.fromRecipe(value).isPresent();
        }

        public boolean matches(BatchRecipe approved) {
            return audioMode == approved.audioMode() && lutApplied == approved.videoTreatment().lut().isPresent();
        }
    }
}
