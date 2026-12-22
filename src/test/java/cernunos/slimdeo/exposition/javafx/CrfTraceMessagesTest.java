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

import static org.junit.jupiter.api.Assertions.assertFalse;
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

    @Test
    void putsTheAlternativeFullFileMeasurementsBeforeTheTechnicalTrace() {
        var smaller = attempt(21, "94.738727", 23_543_186, Outcome.MISSED, Outcome.MET,
                Reason.MEASURED_BRACKET);
        var target = attempt(19, "95.23972", 28_007_496, Outcome.MET, Outcome.MISSED,
                Reason.NEAR_SIZE_BOUNDARY_PROBE);
        var neither = attempt(20, "94.949999", 25_535_395, Outcome.MISSED, Outcome.MISSED,
                Reason.MEASURED_BRACKET_EXHAUSTED);
        var trace = new CrfSearchTrace(Origin.HISTORY, List.of(smaller, target, neither), Reason.MEASURED_BRACKET_EXHAUSTED);
        var result = new Av1ConversionResult(Path.of("candidate.mkv"), 95, 21, smaller.vmaf(), 24_743_529,
                23_543_186, Optional.of(PublicationDecision.BELOW_QUALITY_TARGET.name()), false, Optional.empty(),
                Optional.empty(), List.of(), Optional.empty(), Optional.empty(), Optional.of(trace));

        String details = new Messages(Locale.FRENCH).conversionResult(result);

        int heading = details.indexOf("Autres mesures sur la vidéo entière");
        int searchHeading = details.indexOf("Recherche CRF");
        assertTrue(heading > 0 && searchHeading > heading, details);
        String summary = details.substring(heading, searchHeading);
        assertTrue(summary.contains("Plus petit essai à la cible VMAF sans gain de taille  ·  CRF 19  ·  VMAF 95,23972"));
        assertTrue(summary.contains("Plus petit essai sous la cible VMAF sans gain de taille  ·  CRF 20  ·  VMAF 94,949999"));
        assertFalse(summary.contains("CRF 21"));
        assertTrue(details.contains("Essai près de la taille de l’original"));
        assertTrue(details.endsWith("Intervalle mesuré épuisé"));
    }

    private static Attempt attempt(int crf, String score, long bytes, Outcome quality, Outcome size, Reason reason) {
        return new Attempt(Phase.FULL_FILE, crf, Optional.of(new BigDecimal(score)), OptionalLong.of(bytes), quality,
                size, OptionalInt.empty(), reason, OptionalLong.empty());
    }
}
