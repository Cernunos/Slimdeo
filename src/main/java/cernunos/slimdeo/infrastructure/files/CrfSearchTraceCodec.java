// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Properties;
import cernunos.slimdeo.application.conversion.CrfSearchTrace;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Attempt;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Origin;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Outcome;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Phase;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Reason;

import static cernunos.slimdeo.infrastructure.files.BatchStateCodec.put;
import static cernunos.slimdeo.infrastructure.files.BatchStateCodec.required;

/** Compact, versioned diagnostic extension of a row result. */
final class CrfSearchTraceCodec {
    private static final String VERSION = Integer.toString(CrfSearchTrace.SCHEMA_VERSION);

    private CrfSearchTraceCodec() { }

    static void write(Properties data, String prefix, CrfSearchTrace trace) {
        put(data, prefix + "version", VERSION);
        put(data, prefix + "origin", trace.origin());
        put(data, prefix + "stop", trace.stopReason());
        put(data, prefix + "count", trace.attempts().size());
        for (int index = 0; index < trace.attempts().size(); index++) {
            put(data, prefix + index, encode(trace.attempts().get(index)));
        }
    }

    static Optional<CrfSearchTrace> read(Properties data, String prefix) {
        if (!VERSION.equals(data.getProperty(prefix + "version"))) {
            return Optional.empty();
        }
        try {
            int count = Integer.parseInt(required(data, prefix + "count"));
            if (count < 0 || count > CrfSearchTrace.MAX_ATTEMPTS) {
                return Optional.empty();
            }
            var attempts = new ArrayList<Attempt>(count);
            for (int index = 0; index < count; index++) {
                attempts.add(decode(required(data, prefix + index)));
            }
            return Optional.of(new CrfSearchTrace(Origin.valueOf(required(data, prefix + "origin")), attempts,
                    Reason.valueOf(required(data, prefix + "stop"))));
        } catch (IllegalArgumentException malformed) {
            // The diagnostic extension is separate from the durable decision and publication receipt.
            return Optional.empty();
        }
    }

    private static String encode(Attempt attempt) {
        String observation = String.join("|", attempt.phase().name(), Integer.toString(attempt.crf()),
                attempt.vmaf().map(BigDecimal::toString).orElse(""), optionalLong(attempt.candidateBytes()),
                attempt.quality().name(), attempt.size().name(),
                attempt.nextCrf().isPresent() ? Integer.toString(attempt.nextCrf().orElseThrow()) : "",
                attempt.reason().name(), optionalLong(attempt.elapsedMillis()));
        return attempt.encoderRecipe().map(recipe -> observation + "|" + recipe).orElse(observation);
    }

    private static String optionalLong(OptionalLong value) {
        return value.isPresent() ? Long.toString(value.orElseThrow()) : "";
    }

    private static Attempt decode(String value) {
        String[] parts = value.split("\\|", -1);
        if (parts.length != 9 && parts.length != 10) {
            throw new IllegalArgumentException("Invalid stored CRF observation");
        }
        return new Attempt(Phase.valueOf(parts[0]), Integer.parseInt(parts[1]),
                parts[2].isEmpty() ? Optional.empty() : Optional.of(new BigDecimal(parts[2])), readLong(parts[3]),
                Outcome.valueOf(parts[4]), Outcome.valueOf(parts[5]),
                parts[6].isEmpty() ? OptionalInt.empty() : OptionalInt.of(Integer.parseInt(parts[6])),
                Reason.valueOf(parts[7]), readLong(parts[8]),
                parts.length == 9 || parts[9].isEmpty() ? Optional.empty() : Optional.of(parts[9]));
    }

    private static OptionalLong readLong(String value) {
        return value.isEmpty() ? OptionalLong.empty() : OptionalLong.of(Long.parseLong(value));
    }
}
