// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.CrfSearchTrace;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Attempt;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Origin;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Outcome;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Phase;
import cernunos.slimdeo.application.conversion.CrfSearchTrace.Reason;
import cernunos.slimdeo.domain.quality.PublicationDecision;

import static org.junit.jupiter.api.Assertions.assertTrue;

class CrfTraceMessagesTest {
    @Test
    void showsTheDoubleRefusalAndTheBudgetDecisionInFrench() {
        var first = new Attempt(Phase.FULL_FILE, 24, Optional.of(new BigDecimal("93.9")), OptionalLong.of(21_000_000),
                Outcome.MISSED, Outcome.MET, OptionalInt.of(23), Reason.EXTRA_BRACKET_PROBE, OptionalLong.of(2500));
        var second = new Attempt(Phase.FULL_FILE, 23, Optional.of(new BigDecimal("94.916653")),
                OptionalLong.of(33_528_613), Outcome.MISSED, Outcome.MISSED, OptionalInt.empty(),
                Reason.BUDGET_EXHAUSTED, OptionalLong.of(2843));
        var trace = new CrfSearchTrace(Origin.HISTORY, List.of(first, second), Reason.BUDGET_EXHAUSTED);
        var result = new Av1ConversionResult(Path.of("candidate.mkv"), 95, 23, second.vmaf(), 26_499_451,
                33_528_613, Optional.of(PublicationDecision.BELOW_QUALITY_TARGET.name()), false, Optional.empty(),
                Optional.empty(), List.of(), Optional.empty(), Optional.empty(), Optional.of(trace));

        String details = new Messages(Locale.FRENCH).conversionResult(result);

        assertTrue(details.startsWith("La sortie a été refusée, car le score VMAF est inférieur à la cible"
                + " et le fichier converti est de taille égale ou supérieure à l’original."));
        assertTrue(details.contains("Recherche CRF  ·  Départ  Historique local"));
        assertTrue(details.contains("→ CRF 23  ·  Essai supplémentaire dans l’intervalle mesuré"));
        int searchHeading = details.indexOf("Recherche CRF");
        int firstAttempt = details.indexOf("CRF 24", searchHeading);
        assertTrue(firstAttempt > searchHeading && firstAttempt < details.indexOf("VMAF 94,916653", searchHeading));
        assertTrue(details.endsWith("Nombre maximal d’essais atteint"));
    }
}
