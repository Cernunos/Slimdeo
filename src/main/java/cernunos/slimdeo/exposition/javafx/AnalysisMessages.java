// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch.Estimate;
import cernunos.slimdeo.application.conversion.AnalysisBudgetExceededException;
import cernunos.slimdeo.application.conversion.Av1Analysis;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.MkvSizeEstimate;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;

/** Formats analysis results and separates measured, partial and refused rows. */
final class AnalysisMessages {
    private enum AnalysisStatus { TARGET_MET, BELOW_TARGET, PARTIAL, UNSUPPORTED, DOWNLOAD_REQUIRED, FAILED }

    private final Messages messages;

    AnalysisMessages(Messages messages) {
        this.messages = messages;
    }

    String summary(List<Estimate> estimates) {
        if (estimates.isEmpty()) {
            return messages.text("analysis.summaryEmpty");
        }
        var counts = new EnumMap<AnalysisStatus, Integer>(AnalysisStatus.class);
        BigInteger minimumBytes = BigInteger.ZERO;
        BigInteger maximumBytes = BigInteger.ZERO;
        int covered = 0;
        for (Estimate estimate : estimates) {
            counts.merge(outcome(estimate), 1, Integer::sum);
            if (estimate.analysis().map(Av1Analysis::mkvSize).orElse(null) instanceof MkvSizeEstimate.Range range) {
                minimumBytes = minimumBytes.add(BigInteger.valueOf(range.minimumBytes()));
                maximumBytes = maximumBytes.add(BigInteger.valueOf(range.maximumBytes()));
                covered++;
            }
        }
        var results = counts.entrySet().stream()
                .map(result -> messages.format("analysis.count." + result.getKey().name(), result.getValue())).toList();
        String total = covered == 0 ? messages.text("analysis.unavailable") : formatMkvRange(minimumBytes, maximumBytes);
        return messages.format("analysis.summary", String.join("  ·  ", results)) + "\n"
                + messages.format("analysis.mkv.summary", total, covered, estimates.size());
    }

    String status(Estimate estimate) {
        return messages.text("analysis.status." + outcome(estimate).name());
    }

    String cell(Estimate estimate) {
        String size = estimate.analysis().map(Av1Analysis::mkvSize).map(this::analysisMkvValue)
                .orElseGet(() -> messages.text("analysis.unavailable"));
        return status(estimate) + "\n" + size;
    }

    private static AnalysisStatus outcome(Estimate estimate) {
        return switch (estimate.error().orElse(null)) {
            case ConversionPreflightException failure when failure.reason() == ConversionPreflightException.Reason.SOURCE_DOWNLOAD_REQUIRED ->
                    AnalysisStatus.DOWNLOAD_REQUIRED;
            case AnalysisBudgetExceededException _ -> AnalysisStatus.PARTIAL;
            case UnsupportedSourceException _ -> AnalysisStatus.UNSUPPORTED;
            case null -> estimate.analysis().orElseThrow().reachesSampleTarget() ? AnalysisStatus.TARGET_MET : AnalysisStatus.BELOW_TARGET;
            default -> AnalysisStatus.FAILED;
        };
    }

    String details(Estimate estimate) {
        if (estimate.error().isPresent()) {
            var failure = estimate.error().orElseThrow();
            String description = messages.analysisError(failure) + "\n\n" + messages.text("analysis.unmeasured") + "\n"
                    + messages.format("analysis.mkv.detail", messages.text("analysis.unavailable"));
            if (failure instanceof AnalysisBudgetExceededException exceeded) {
                var lines = new ArrayList<>(List.of(description, "", messages.text("analysis.boundedScope")));
                messages.appendStageCosts(lines, exceeded.costs());
                return String.join("\n", lines);
            }
            return description;
        }
        Av1Analysis analysis = estimate.analysis().orElseThrow();
        String score = messages.format("analysis.score", messages.formatScore(analysis.sampledVmaf(), 6));
        String threshold = messages.format("conversion.result.target", estimate.targetVmaf());
        var lines = new ArrayList<>(List.of(
                messages.text(analysis.reachesSampleTarget() ? "analysis.atTarget" : "analysis.belowTarget"),
                score + "  ·  " + threshold,
                messages.format("analysis.mkv.detail", analysisMkvValue(analysis.mkvSize()))));
        if (analysis.mkvSize() instanceof MkvSizeEstimate.Unavailable reason) {
            lines.add(messages.text("analysis.mkv.reason." + reason.name()));
        }
        lines.addAll(List.of(
                messages.format("analysis.estimate", analysis.estimatedVideoBytes().isPresent()
                        ? messages.fileSize(analysis.estimatedVideoBytes().getAsLong()) : messages.text("analysis.unavailable")),
                messages.format("analysis.sourceSize", messages.fileSize(analysis.sourceBytes()))));
        if (analysis.boundedPreflight()) {
            lines.addFirst(messages.text("analysis.boundedScope"));
        } else {
            lines.addAll(List.of("", messages.text("analysis.scope")));
        }
        lines.addAll(List.of("", messages.format("analysis.setting", analysis.crf())));
        messages.appendStageCosts(lines, analysis.costs());
        return String.join("\n", lines);
    }

    private String analysisMkvValue(MkvSizeEstimate estimate) {
        if (estimate instanceof MkvSizeEstimate.Range range) {
            return formatMkvRange(BigInteger.valueOf(range.minimumBytes()), BigInteger.valueOf(range.maximumBytes()));
        }
        return messages.text("analysis.unavailable");
    }

    private String formatMkvRange(BigInteger minimum, BigInteger maximum) {
        return messages.format("analysis.mkv.range", formatMkvBound(minimum, RoundingMode.FLOOR),
                formatMkvBound(maximum, RoundingMode.CEILING));
    }

    private String formatMkvBound(BigInteger bytes, RoundingMode rounding) {
        BigDecimal value = new BigDecimal(bytes);
        BigDecimal factor = BigDecimal.valueOf(1024);
        int unit = 0;
        while (value.compareTo(factor) >= 0 && unit < 6) {
            value = value.divide(factor);
            unit++;
        }
        return messages.format("size.value", value.setScale(unit == 0 ? 0 : 2, rounding), messages.text("size.unit." + unit));
    }
}
