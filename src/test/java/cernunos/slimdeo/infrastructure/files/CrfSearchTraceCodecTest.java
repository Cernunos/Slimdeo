// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.batch.StoredRow;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recovery.Kind;
import cernunos.slimdeo.application.conversion.CrfSearchTrace;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Attempt;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Origin;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Outcome;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Reason;
import cernunos.slimdeo.domain.quality.PublicationDecision;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CrfSearchTraceCodecTest {
    private static final String PREFIX = "row.result.crfTrace.";
    private final UUID batch = UUID.randomUUID();
    private final UUID rowId = UUID.randomUUID();

    @TempDir
    Path directory;

    @Test
    void roundTripsACompleteRefusalWithItsOrderedDiagnostic() throws Exception {
        var original = row(Optional.of(trace()));
        var data = BatchStateCodec.encodeRow(batch, 0, rowId, original);

        assertEquals(original, BatchStateCodec.decodeRow(data, batch, 0, rowId));
        assertEquals("1", data.getProperty(PREFIX + "version"));
    }

    @Test
    void roundTripsARecoveryMeasurementAlongsideTheLegacyFields() throws Exception {
        var before = trace();
        var recipe = Kind.AOM_PORTRAIT.recipeId();
        var recovery = new Attempt(CrfSearchTrace.Phase.FULL_FILE, 23, Optional.of(new BigDecimal("94.95")),
                OptionalLong.of(25_286_421), Outcome.MISSED, Outcome.MET, OptionalInt.empty(),
                Reason.RECOVERY_ENDED, OptionalLong.of(3640), Optional.of(recipe));
        var trace = new CrfSearchTrace(before.origin(), List.of(before.attempts().getFirst(),
                before.attempts().getLast(), recovery), Reason.RECOVERY_ENDED);
        var original = row(Optional.of(trace));

        var data = BatchStateCodec.encodeRow(batch, 0, rowId, original);
        assertEquals(9, data.getProperty(PREFIX + "0").split("\\|", -1).length);
        assertEquals(recipe, data.getProperty(PREFIX + "2").split("\\|", -1)[9]);
        assertEquals(original, BatchStateCodec.decodeRow(data, batch, 0, rowId));
    }

    @Test
    void missingNewerOrMalformedOptionalTraceRetainsTheSavedDecision() throws Exception {
        var original = row(Optional.of(trace()));
        var data = BatchStateCodec.encodeRow(batch, 0, rowId, original);
        var withoutTrace = row(Optional.empty());

        data.setProperty(PREFIX + "version", "89");
        assertEquals(withoutTrace, BatchStateCodec.decodeRow(data, batch, 0, rowId));
        data.setProperty(PREFIX + "version", "1");
        data.setProperty(PREFIX + "0", "Malformed diagnostic row");
        assertEquals(withoutTrace, BatchStateCodec.decodeRow(data, batch, 0, rowId));
        data.remove(PREFIX + "version");
        assertEquals(withoutTrace, BatchStateCodec.decodeRow(data, batch, 0, rowId));
    }

    private StoredRow row(Optional<CrfSearchTrace> trace) {
        var result = new Av1ConversionResult(directory.resolve("destination.mkv"), 95, 23,
                Optional.of(new BigDecimal("94.916653")), 26_499_451, 33_528_613,
                Optional.of(PublicationDecision.BELOW_QUALITY_TARGET.name()), false, Optional.empty(),
                Optional.empty(), List.of(), Optional.empty(), Optional.empty(), trace);
        return new StoredRow(Phase.REJECTED, Optional.of(result), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static CrfSearchTrace trace() {
        var sample = new Attempt(CrfSearchTrace.Phase.EXCERPTS, 23, Optional.of(new BigDecimal("95.147")),
                OptionalLong.empty(), Outcome.MET, Outcome.UNKNOWN, OptionalInt.of(23), Reason.SAMPLE_SEED,
                OptionalLong.of(179));
        var full = new Attempt(CrfSearchTrace.Phase.FULL_FILE, 23, Optional.of(new BigDecimal("94.916653")),
                OptionalLong.of(33_528_613), Outcome.MISSED, Outcome.MISSED,
                OptionalInt.empty(), Reason.STOP_CONFLICTING_CONSTRAINTS, OptionalLong.of(2_320));
        return new CrfSearchTrace(Origin.EXCERPTS, List.of(sample, full), Reason.STOP_CONFLICTING_CONSTRAINTS);
    }
}
