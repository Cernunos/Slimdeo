// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import cernunos.slimdeo.application.batch.BatchOutcome.Outcome;

/** Anonymous, additive representation of the application outcome; no media paths or identities. */
final class BatchOutcomeJson {
    private BatchOutcomeJson() {
    }

    static Map<String, Object> describe(BatchOutcome outcome) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("schema_version", 1);
        fields.put("overall", summary(outcome.overall()));
        fields.put("profiles", outcome.profiles().stream().map(BatchOutcomeJson::profile).toList());
        var time = new LinkedHashMap<String, Object>();
        time.put("completed", outcome.processingTime().completed());
        time.put("measured", outcome.processingTime().measured());
        outcome.processingTime().elapsed().ifPresent(value -> time.put("cumulative_duration", value.toString()));
        outcome.wallElapsed().ifPresent(value -> time.put("wall_duration", value.toString()));
        fields.put("timing", Collections.unmodifiableMap(time));
        return Collections.unmodifiableMap(fields);
    }

    private static Map<String, Object> profile(BatchOutcome.Profile profile) {
        var fields = new LinkedHashMap<String, Object>();
        profile.codec().ifPresent(value -> fields.put("source_codec", value));
        fields.put("orientation", profile.orientation().name());
        fields.put("summary", summary(profile.summary()));
        return Collections.unmodifiableMap(fields);
    }

    private static Map<String, Object> summary(BatchOutcome.Summary summary) {
        var fields = new LinkedHashMap<String, Object>();
        var counts = new LinkedHashMap<String, Integer>();
        for (var status : Outcome.values()) {
            counts.put(status.name(), summary.count(status));
        }
        fields.put("row_count", summary.savings().total());
        fields.put("counts", Collections.unmodifiableMap(counts));
        fields.put("storage", storage(summary));
        fields.put("quality", quality(summary.quality()));
        return Collections.unmodifiableMap(fields);
    }

    private static Map<String, Object> storage(BatchOutcome.Summary summary) {
        var savings = summary.savings();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("available_outputs", savings.available());
        fields.put("size_measured", savings.measured());
        fields.put("source_bytes", savings.sourceBytes());
        fields.put("output_bytes", savings.mkvBytes());
        fields.put("potential_saved_bytes", savings.savedBytes());
        savings.savingsFraction().ifPresent(value -> fields.put("savings_fraction", value));
        savings.vmaf().ifPresent(range -> fields.put("available_vmaf_points", range(range)));
        fields.put("retained_source_bytes", summary.retainedSourceBytes());
        fields.put("retained_size_measured", summary.retainedSizeMeasured());
        fields.put("retained_size_unknown", summary.retainedSizeUnknown());
        return Collections.unmodifiableMap(fields);
    }

    private static Map<String, Object> quality(BatchQuality quality) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("published", quality.published());
        fields.put("targets", quality.targets());
        fields.put("target_met", quality.targetMet());
        fields.put("below_target", quality.belowTarget());
        fields.put("target_unknown", quality.targetUnknown());
        fields.put("complete_proof_recorded", quality.proofComplete());
        fields.put("complete_proof_unknown", quality.proofUnknown());
        fields.put("recorded_vmaf_measured", quality.vmafMeasured());
        quality.vmaf().ifPresent(value -> fields.put("recorded_vmaf_points", range(value)));
        fields.put("chroma_measured", quality.chromaMeasured());
        fields.put("chroma_met", quality.chromaMet());
        quality.minimumChromaPsnr().ifPresent(value -> fields.put("minimum_chroma_psnr_db", value));
        fields.put("passage_measured", quality.passageMeasured());
        quality.minimumPercentile5().ifPresent(value -> fields.put("minimum_percentile5_points", value));
        quality.minimumWorstPassage().ifPresent(value -> fields.put("minimum_worst_passage_points", value));
        return Collections.unmodifiableMap(fields);
    }

    private static Map<String, Object> range(BatchSavings.ScoreRange range) {
        return Map.of("min", range.min(), "max", range.max());
    }
}
