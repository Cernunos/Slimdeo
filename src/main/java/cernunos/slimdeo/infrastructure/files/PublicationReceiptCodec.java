// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.util.EnumMap;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Properties;
import java.util.function.Function;
import cernunos.slimdeo.application.conversion.PublicationReceipt;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import static cernunos.slimdeo.infrastructure.files.BatchStateCodec.booleanValue;
import static cernunos.slimdeo.infrastructure.files.BatchStateCodec.longValue;
import static cernunos.slimdeo.infrastructure.files.BatchStateCodec.optional;
import static cernunos.slimdeo.infrastructure.files.BatchStateCodec.put;
import static cernunos.slimdeo.infrastructure.files.BatchStateCodec.putOptional;
import static cernunos.slimdeo.infrastructure.files.BatchStateCodec.required;

/** The receipt has its own version inside the existing atomic result record. */
final class PublicationReceiptCodec {
    private static final String VERSION = Integer.toString(PublicationReceipt.SCHEMA_VERSION);

    private PublicationReceiptCodec() { }

    static void write(Properties data, String prefix, PublicationReceipt receipt) {
        put(data, prefix + "version", VERSION);
        put(data, prefix + "policy", PublicationReceipt.POLICY_ID);
        put(data, prefix + "modelName", receipt.modelName());
        put(data, prefix + "modelVersion", receipt.modelVersion());
        put(data, prefix + "coverage", receipt.coverage());
        put(data, prefix + "expectedFrames", receipt.expectedFrames());
        put(data, prefix + "measuredFrames", receipt.measuredFrames());
        receipt.mediaChecks().forEach((check, result) -> put(data, prefix + "media." + check.name(), result));
        var recipe = receipt.recipe();
        put(data, prefix + "audioMode", recipe.audioMode());
        put(data, prefix + "lutApplied", recipe.lutApplied());
        putOptional(data, prefix + "encoderRecipe", recipe.encoderRecipeId());
        recipe.preset().ifPresent(value -> put(data, prefix + "preset", value));
    }

    static Optional<PublicationReceipt> read(Properties data, String prefix) {
        if (!VERSION.equals(data.getProperty(prefix + "version"))) {
            return Optional.empty();
        }
        if (!PublicationReceipt.POLICY_ID.equals(required(data, prefix + "policy"))) {
            throw new IllegalArgumentException("Invalid stored publication policy");
        }
        var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
        for (var check : MediaCheck.values()) {
            optional(data, prefix + "media." + check.name(), CheckResult::valueOf).ifPresent(result -> checks.put(check, result));
        }
        var preset = optional(data, prefix + "preset", Integer::parseInt).map(OptionalInt::of).orElseGet(OptionalInt::empty);
        var recipe = new PublicationReceipt.Recipe(AudioMode.valueOf(required(data, prefix + "audioMode")),
                booleanValue(data, prefix + "lutApplied"), optional(data, prefix + "encoderRecipe", Function.identity()),
                preset);
        return Optional.of(new PublicationReceipt(required(data, prefix + "modelName"), required(data, prefix + "modelVersion"),
                Coverage.valueOf(required(data, prefix + "coverage")), longValue(data, prefix + "expectedFrames"),
                longValue(data, prefix + "measuredFrames"), checks, recipe));
    }
}
