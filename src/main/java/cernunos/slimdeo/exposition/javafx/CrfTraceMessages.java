// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recovery.Kind;
import cernunos.slimdeo.application.conversion.CrfRejectionMeasurements;
import cernunos.slimdeo.application.conversion.CrfSearchTrace;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Attempt;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Origin;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Phase;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Reason;

/** Formats CRF observations as part of the existing conversion details. */
final class CrfTraceMessages {
    private CrfTraceMessages() { }

    static String rejectionReason(Messages messages, Av1ConversionResult result, String rejection, boolean sizesKnown) {
        if ("NO_SIZE_GAIN".equals(rejection) && sizesKnown) {
            if (result.candidateBytes() == result.sourceBytes()) {
                return messages.text("conversion.rejection.sameSize");
            }
            if (result.candidateBytes() > result.sourceBytes()) {
                return messages.text("conversion.rejection.larger");
            }
        }
        if ("BELOW_QUALITY_TARGET".equals(rejection) && sizesKnown && result.candidateBytes() >= result.sourceBytes()) {
            return messages.text("conversion.search.rejection.both");
        }
        return messages.textOr("conversion.rejection." + rejection, "conversion.rejection.unknown");
    }

    static void appendTail(Messages messages, List<String> lines, Av1ConversionResult result) {
        appendMeasurements(messages, lines, result);
        messages.appendStageCosts(lines, result.costs());
        result.searchTrace().ifPresent(trace -> append(messages, lines, trace));
    }

    private static void appendMeasurements(Messages messages, List<String> lines, Av1ConversionResult result) {
        var measurements = CrfRejectionMeasurements.summarize(result).stream()
                .filter(value -> value.crf() != result.crf() || value.candidateBytes() != result.candidateBytes()
                        || result.vmafScore().filter(score -> score.compareTo(value.vmaf()) == 0).isEmpty())
                .toList();
        if (measurements.isEmpty()) {
            return;
        }
        lines.add("");
        lines.add(messages.text("conversion.search.measurements"));
        for (var value : measurements) {
            String label = messages.text("conversion.search.measurement." + value.kind().name());
            String size = messages.format("report.fileSize", value.candidateBytes());
            lines.add(String.join("  ·  ", label, "CRF " + value.crf(), "VMAF " + messages.formatScore(value.vmaf(), 6),
                    size));
        }
    }

    private static void append(Messages messages, List<String> lines, CrfSearchTrace trace) {
        lines.add("");
        String origin = trace.origin() == Origin.HISTORY ? "conversion.search.history" : "cost.step.SAMPLING";
        lines.add(messages.format("conversion.search.heading", messages.text(origin)));
        trace.attempts().forEach(attempt -> lines.add(attemptLine(messages, attempt)));
        lines.add(messages.format("conversion.search.stop", messages.text(stopKey(trace.stopReason()))));
    }

    private static String attemptLine(Messages messages, Attempt attempt) {
        var terms = new ArrayList<String>();
        boolean excerpts = attempt.phase() == Phase.EXCERPTS;
        terms.add(messages.text(excerpts ? "cost.step.SAMPLING" : "cost.step.VERIFYING"));
        attempt.encoderRecipe().flatMap(Kind::fromRecipe).ifPresent(kind -> terms.add(
                kind == Kind.SVT_VISUAL ? "SVT-AV1 6 (VQ)" : "libaom (cpu-used 6)"));
        terms.add("CRF " + attempt.crf());
        attempt.vmaf().ifPresent(score -> terms.add("VMAF " + messages.formatScore(score, 6)));
        attempt.candidateBytes().ifPresent(bytes -> terms.add(messages.format("report.fileSize", bytes)));
        attempt.elapsedMillis().ifPresent(elapsed -> terms.add(messages.formatDuration(Duration.ofMillis(elapsed))));
        if (attempt.reason() == Reason.RESTART_FROM_EXCERPTS) {
            terms.add("→ " + messages.text("cost.step.SAMPLING"));
        } else {
            attempt.nextCrf().ifPresent(crf -> terms.add("→ CRF " + crf));
        }
        if (attempt.reason() == Reason.EXTRA_BRACKET_PROBE) {
            terms.add(messages.text("conversion.search.extraProbe"));
        } else if (attempt.reason() == Reason.NEAR_SIZE_BOUNDARY_PROBE) {
            terms.add(messages.text("conversion.search.sizeProbe"));
        } else if (attempt.reason() == Reason.RECOVERY_RECIPE) {
            terms.add(messages.text("conversion.search.recovery"));
        }
        return String.join("  ·  ", terms);
    }

    private static String stopKey(Reason reason) {
        return "conversion.search.reason." + switch (reason) {
            case BUDGET_EXHAUSTED -> "budget";
            case NO_JUSTIFIED_NEXT_CRF -> "noInterval";
            case MEASURED_BRACKET_EXHAUSTED -> "measuredInterval";
            case STOP_CONFLICTING_CONSTRAINTS -> "conflict";
            case TARGET_MARGIN, PUBLISHED -> "eligible";
            case VERIFICATION_FAILED -> "failure";
            case WORKSPACE_FULL -> "space";
            case RECOVERY_ENDED -> "recoveryEnded";
            default -> "ended";
        };
    }
}
