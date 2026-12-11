// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.Av1ConversionResult;
import io.github.cernunos.slimdeo.application.BatchFiles.FileIdentity;
import io.github.cernunos.slimdeo.application.BatchImportException;
import io.github.cernunos.slimdeo.application.BatchPlan;
import io.github.cernunos.slimdeo.application.BatchPlan.Problem;
import io.github.cernunos.slimdeo.application.BatchStoreException;
import io.github.cernunos.slimdeo.application.ConversionPreflightException;
import io.github.cernunos.slimdeo.application.ConvertAv1.Step;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.State;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch.Update;
import io.github.cernunos.slimdeo.application.DurableAv1Batch.Snapshot;
import io.github.cernunos.slimdeo.application.EncodingToolStatus;
import io.github.cernunos.slimdeo.application.PassageReport;
import io.github.cernunos.slimdeo.application.VideoInspectionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessagesTest {
    @Test
    void frenchUsesTheFrenchCatalog() {
        var messages = new Messages(Locale.FRENCH);

        assertEquals("Analyser une vidéo…", messages.text("action.chooseVideo"));
    }

    @Test
    void unsupportedLanguageUsesEnglish() {
        var messages = new Messages(Locale.forLanguageTag("qab"));

        assertEquals("Inspect a video…", messages.text("action.chooseVideo"));
    }

    @Test
    void addingOneTranslationFileEnablesTheLanguageAndMissingKeysUseEnglish() {
        var messages = new Messages(Locale.forLanguageTag("qaa-BR"));

        assertEquals("Escolher um vídeo…", messages.text("action.chooseVideo"));
        assertEquals("Choose a video to inspect", messages.text("dialog.chooseVideo"));
    }

    @Test
    void formatsNumbersAndKeepsAFileNameAsData() {
        var messages = new Messages(Locale.ROOT);

        assertEquals("Size  12,345 bytes", messages.format("report.fileSize", 12345));
        assertEquals("Inspecting Amy’s {2026}.mkv…", messages.format("status.inspecting", "Amy’s {2026}.mkv"));
    }

    @Test
    void showsTheVersionsAndCapabilitiesOfInstalledTools() {
        var french = new Messages(Locale.FRENCH);
        var tools = new EncodingToolStatus(Optional.of("8.0.1"), Optional.of("8.0.2"), true, true);

        assertEquals("""
                FFmpeg  8.0.1
                ffprobe  8.0.2
                Encodeur SVT-AV1 (libsvtav1)  Disponible
                Filtre VMAF (libvmaf)  Disponible""", french.toolsStatus(tools));
    }

    @Test
    void identifiesMissingToolsAndExplainsHowToInstallThem() {
        var english = new Messages(Locale.ROOT);
        var tools = new EncodingToolStatus(Optional.of("8.0.1"), Optional.empty(), true, false);

        var report = english.toolsStatus(tools);

        assertTrue(report.contains("FFmpeg  8.0.1"));
        assertTrue(report.contains("ffprobe  Not found on the PATH"));
        assertTrue(report.contains("VMAF filter (libvmaf)  Missing from this FFmpeg build"));
        assertTrue(report.contains("Install FFmpeg and ffprobe from a build with libsvtav1 and libvmaf."));
    }

    @Test
    void explainsWhatWholeVideoMeasuresAndHowTheyAffectPublication() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ROOT);

        assertTrue(french.qualityHelp().contains("points"));
        assertTrue(french.qualityHelp().contains("vidéo entière"));
        assertTrue(french.qualityHelp().contains("fenêtre d’environ une seconde"));
        assertTrue(french.qualityHelp().contains("comparaison pixel à pixel"));
        assertTrue(english.qualityHelp().contains("5th percentile"));
        assertTrue(english.qualityHelp().contains("smaller output"));
        assertNotEquals(french.text("conversion.targetHelp"), english.text("conversion.targetHelp"));
    }

    @Test
    void aboutReportShowsPackageVersionRuntimeAndExternalToolRequirements() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ROOT);

        String report = french.about("0.1.0", "25.0.2+10", "Windows 11", "amd64");

        assertTrue(report.contains("Slimdeo  0.1.0"));
        assertTrue(report.contains("25.0.2+10  ·  Windows 11 amd64"));
        assertTrue(report.contains("FFmpeg et ffprobe sur le PATH"));
        assertTrue(english.about("0.1.0", "25.0.2+10", "Linux", "amd64").contains("libvmaf"));
    }

    @Test
    void explainsEveryBatchProblemAndStateInFrenchAndEnglish() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ROOT);

        for (var problem : Problem.values()) {
            assertFalse(english.batchProblem(problem).isBlank(), problem.name());
            assertNotEquals(english.batchProblem(problem), french.batchProblem(problem), problem.name());
        }
        for (var state : State.values()) {
            var key = "batch.state." + state.name();
            assertFalse(english.text(key).isBlank(), state.name());
            assertNotEquals(english.text(key), french.text(key), state.name());
        }
        var failedImport = new BatchImportException(Path.of("Vacances {2026}"), new IOException("Access denied"));
        assertTrue(french.preparationError(failedImport).contains("Vacances {2026}"));
    }

    @Test
    void batchUpdatesShowThePhaseAndTheReasonForAFailedRow() {
        var french = new Messages(Locale.FRENCH);
        var running = new Update(0, State.RUNNING, Optional.of(Step.VERIFYING), Optional.empty(), Optional.empty());
        var conflict = new Update(1, State.CONFLICT, Optional.empty(), Optional.empty(),
                Optional.of(new FileAlreadyExistsException("sortie.mkv")));
        var pending = new Update(2, State.NOT_RUN, Optional.empty(), Optional.empty(), Optional.empty());

        assertEquals("Vérification de la vidéo entière…", french.batchUpdate(running));
        assertEquals("Cette destination existe déjà. Choisis un nouveau nom de fichier.", french.batchUpdate(conflict));
        assertEquals("Non lancée", french.batchUpdate(pending));
    }

    @Test
    void restoredSummaryKeepsCompletedAndBlockedRowsSeparateFromThoseToResume() {
        var root = Path.of("videos").toAbsolutePath();
        var first = previewEntry(root, "first");
        var second = previewEntry(root, "second");
        var third = new BatchPlan.Entry(root.resolve("third.mkv"), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.of(Problem.SOURCE_UNAVAILABLE));
        var completed = new Update(0, State.PUBLISHED, Optional.empty(), Optional.empty(), Optional.empty());
        var interrupted = new Update(1, State.INTERRUPTED, Optional.empty(), Optional.empty(), Optional.empty());
        var snapshot = new Snapshot(UUID.randomUUID(), new BatchPlan(List.of(first, second, third)), 97,
                List.of(completed, interrupted), true);

        assertEquals("Published 1  ·  Rejected or failed 0  ·  Incomplete 1  ·  Blocked in preview 1",
                new Messages(Locale.ROOT).savedBatchSummary(snapshot));
        assertEquals("Publiées 1  ·  Refusées ou en erreur 0  ·  Inachevées 1  ·  Bloquées dès l’aperçu 1",
                new Messages(Locale.FRENCH).savedBatchSummary(snapshot));
    }

    private static BatchPlan.Entry previewEntry(Path root, String name) {
        Path source = root.resolve(name + ".mkv");
        var identity = new FileIdentity(source, Optional.empty(), 1000, Instant.EPOCH, Instant.EPOCH);
        return new BatchPlan.Entry(source, Optional.of(identity), Optional.of(root),
                Optional.of(root.resolve(name + "-av1.mkv")), Optional.empty());
    }

    @Test
    void translatesEveryJournalFailureAndSuggestsANewNameForAnOccupiedExport() {
        var english = new Messages(Locale.ROOT);
        var french = new Messages(Locale.FRENCH);
        for (var reason : BatchStoreException.Reason.values()) {
            var failure = new BatchStoreException(reason);
            assertFalse(english.queueError(failure).isBlank(), reason.name());
            assertFalse(french.queueError(failure).isBlank(), reason.name());
            assertNotEquals(english.queueError(failure), french.queueError(failure), reason.name());
        }
        assertTrue(french.queueError(new FileAlreadyExistsException("essais.csv")).contains("nouveau nom"));
    }

    @Test
    void distinguishesUncheckedCapabilitiesWhenFfmpegIsMissing() {
        var french = new Messages(Locale.FRENCH);
        var tools = new EncodingToolStatus(Optional.empty(), Optional.of("8.0.2"), false, false);

        var report = french.toolsStatus(tools);

        assertTrue(report.contains("FFmpeg  Introuvable dans le PATH"));
        assertTrue(report.contains("ffprobe  8.0.2"));
        assertTrue(report.contains("Encodeur SVT-AV1 (libsvtav1)  Non vérifié"));
        assertTrue(report.contains("Filtre VMAF (libvmaf)  Non vérifié"));
    }

    @Test
    void explainsEveryPreflightRejectionInBothLanguages() {
        var english = new Messages(Locale.ROOT);
        var french = new Messages(Locale.FRENCH);

        for (var reason : ConversionPreflightException.Reason.values()) {
            var failure = new ConversionPreflightException(reason);
            String englishExplanation = english.conversionError(failure);
            String frenchExplanation = french.conversionError(failure);
            assertFalse(englishExplanation.isBlank(), reason.name());
            assertFalse(frenchExplanation.isBlank(), reason.name());
            assertNotEquals(englishExplanation, frenchExplanation, reason.name());
        }

        var failure = new ConversionPreflightException(ConversionPreflightException.Reason.INSUFFICIENT_SPACE);
        assertTrue(french.conversionError(failure).contains("Libère de la place ou choisis un autre dossier."));
        assertEquals("Cette destination existe déjà. Choisis un nouveau nom de fichier.",
                french.conversionError(new FileAlreadyExistsException("video.mkv")));
    }

    @Test
    void putsTheActionBeforeBoundedTechnicalDetailsWhenTheToolCheckFails() {
        var english = new Messages(Locale.ROOT);
        var french = new Messages(Locale.FRENCH);
        String details = "Unrecognised output from FFmpeg ".repeat(20);
        var cause = new IOException(details);
        var failure = new ConversionPreflightException(ConversionPreflightException.Reason.TOOL_CHECK_FAILED, cause);

        var report = french.conversionError(failure);

        assertTrue(report.startsWith("Slimdeo n’a pas pu vérifier les outils vidéo."));
        assertTrue(report.endsWith("\n\n" + details.substring(0, 400) + "…"));
        assertTrue(english.toolsError(cause).startsWith("Slimdeo could not verify the video tools."));
    }

    @Test
    void showsTheSelectedTargetAndTheMeasuredScoreWhenQualityFallsShort() {
        var french = new Messages(Locale.FRENCH);
        var result = new Av1ConversionResult(Path.of("candidate.mkv"), 99, 14,
                Optional.of(new BigDecimal("98.997")), 2000, 1000, Optional.of("BELOW_QUALITY_TARGET"), false);

        var report = french.conversionResult(result).lines().toList();

        assertTrue(report.contains("Candidat rejeté. Le score VMAF est inférieur à la cible choisie."));
        assertTrue(report.contains("Cible VMAF  99 points"));
        assertTrue(report.contains("Score VMAF sur toute la vidéo  98,997 points"));
    }

    @Test
    void showsTheMeasuredPassageAndActualOutputCodecWithLocalNumbers() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ROOT);
        var passage = new PassageReport(new BigDecimal("95.62"), new BigDecimal("96.452"), Duration.ofMillis(1200),
                Duration.ofSeconds(1), 30, 25);
        var result = new Av1ConversionResult(Path.of("conversion.mkv"), 97, 14,
                Optional.of(new BigDecimal("98.712")), 2000, 1000, Optional.empty(), false, Optional.of(passage),
                Optional.of("pcm_s24le"));

        assertTrue(french.conversionResult(result).contains("Score VMAF sur toute la vidéo  98,712"));
        assertTrue(french.conversionResult(result).contains("5e percentile des scores par image  95,62 points"));
        assertTrue(french.conversionResult(result).contains("96,45 points  ·  0:00:01,200 à 0:00:02,200"));
        assertTrue(french.conversionResult(result).contains("À examiner, score sous la cible globale"));
        assertTrue(french.conversionResult(result).startsWith("Vidéo AV1 vérifiée enregistrée"));
        assertTrue(english.conversionResult(result).contains("Review suggested, score below the overall target"));
        assertTrue(french.conversionResult(result).contains("Audio de sortie  PCM 24 bits"));
        assertTrue(english.conversionResult(result).contains("Output audio  24-bit PCM"));
        assertEquals("Passage from 0:00:01.200 to 0:00:02.200", english.passageRange(passage));
    }

    @Test
    void thresholdAppliesToUnroundedWindowWithoutChangingThePublishedState() {
        var french = new Messages(Locale.FRENCH);
        var sufficient = new PassageReport(new BigDecimal("95.62"), new BigDecimal("97.000"), Duration.ZERO,
                Duration.ofSeconds(1), 0, 25);
        var result = new Av1ConversionResult(Path.of("conversion.mkv"), 97, 14,
                Optional.of(new BigDecimal("98.712")), 2000, 1000, Optional.empty(), false, Optional.of(sufficient),
                Optional.empty());

        assertFalse(french.conversionResult(result).contains("À examiner"));
        assertTrue(french.conversionResult(result).startsWith("Vidéo AV1 vérifiée enregistrée"));
    }

    @Test
    void distinguishesReportsWithoutPassageDataAndFilesThatChanged() {
        var french = new Messages(Locale.FRENCH);
        var result = new Av1ConversionResult(Path.of("ancienne-conversion.mkv"), 97, 14,
                Optional.of(new BigDecimal("98.712")), 2000, 1000, Optional.empty(), false);
        var changed = new ConversionPreflightException(ConversionPreflightException.Reason.PREVIEW_FILES_CHANGED);

        assertTrue(french.conversionResult(result).contains("L’analyse par passage est indisponible"));
        assertTrue(french.passageError(changed).contains("La source ou la sortie a changé depuis la conversion"));
        assertFalse(french.passageError(new IOException("/private/media.mkv")).contains("/private/media.mkv"));
    }

    @Test
    void labelsTheAudioChoicesAndExplainsWhatAutomaticModeDoes() {
        var english = new Messages(Locale.ROOT);
        var french = new Messages(Locale.FRENCH);
        for (var mode : AudioMode.values()) {
            assertFalse(english.audioMode(mode).isBlank(), mode.name());
            assertFalse(french.audioMode(mode).isBlank(), mode.name());
            String help = "batch.audio.help." + mode.name();
            assertNotEquals(english.text(help), french.text(help), mode.name());
        }
        assertTrue(french.text("batch.audio.help.AUTO").contains("FLAC 24 bits pour l’AAC"));
    }

    @Test
    void translatesEveryInspectionFailureAndKeepsTheToolDiagnostic() {
        var english = new Messages(Locale.ROOT);
        var french = new Messages(Locale.FRENCH);

        for (var reason : VideoInspectionException.Reason.values()) {
            var failure = new VideoInspectionException(reason);
            assertFalse(english.inspectionError(failure).isBlank(), reason.name());
            assertFalse(french.inspectionError(failure).isBlank(), reason.name());
        }

        var failure = new VideoInspectionException(VideoInspectionException.Reason.PROBE_REJECTED_INPUT,
                "Invalid data found when processing input");
        assertEquals("ffprobe n’a pas pu lire ce fichier.\n\nInvalid data found when processing input",
                french.inspectionError(failure));
    }
}
