// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch.Estimate;
import cernunos.slimdeo.application.batch.BatchStoreException;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.batch.ExecutionTiming;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.conversion.AnalysisBudgetExceededException;
import cernunos.slimdeo.application.conversion.Av1Analysis;
import cernunos.slimdeo.application.conversion.AttemptDetails;
import cernunos.slimdeo.application.conversion.EncoderInvocation;
import cernunos.slimdeo.application.conversion.EncoderInvocation.Encoder;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ChromaReport;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.conversion.DetectedTrack;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.conversion.MkvSizeEstimate;
import cernunos.slimdeo.application.conversion.PassageReport;
import cernunos.slimdeo.application.conversion.PublicationReceipt;
import cernunos.slimdeo.application.conversion.StageCost;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.application.files.BatchFiles.ScanIssue;
import cernunos.slimdeo.application.history.AttemptHistory.ProofPolicy;
import cernunos.slimdeo.application.history.AttemptHistory.RecipeGroup;
import cernunos.slimdeo.application.history.AttemptHistory.Report;
import cernunos.slimdeo.application.history.AttemptHistory.VideoProfile;
import cernunos.slimdeo.application.inspection.ColorTransferConflict;
import cernunos.slimdeo.application.inspection.ColorTransferConflict.Transfer;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.application.inspection.VideoInspectionException;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessagesTest {
    @ParameterizedTest
    @ValueSource(strings = {"en", "de", "fr", "it", "es", "pl", "nl", "ro", "hu", "cs", "zh-CN", "hi"})
    void showsTheRefusedTrackInTheAnalysisDetailsAndConversionReport(String language) {
        var messages = new Messages(Locale.forLanguageTag(language));
        var refusal = UnsupportedSourceException.forAdditionalTrack(new DetectedTrack("data", "bin_data", "gpmd"));
        var estimate = new Estimate(0, 95, Optional.empty(), Optional.of(refusal));
        String report = messages.conversionError(refusal);

        assertTrue(report.startsWith(messages.text("unsupported.ADDITIONAL_TRACK") + "\n"));
        assertTrue(report.contains("data") && report.contains("bin_data") && report.contains("gpmd"));
        assertTrue(messages.analysisDetails(estimate).startsWith(report + "\n"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "de", "fr", "it", "es", "pl", "nl", "ro", "hu", "cs", "zh-CN", "hi"})
    void explainsTheSupportedProfileWhenBoxedQuickTimeMetadataIsRefused(String language) {
        var messages = new Messages(Locale.forLanguageTag(language));
        var refusal = UnsupportedSourceException.forAdditionalTrack(new DetectedTrack("data", "", "mebx"));
        String report = messages.conversionError(refusal);

        assertTrue(report.startsWith(messages.text("unsupported.quickTimeMebx") + "\n"));
        assertTrue(report.contains("H.264") && report.contains("AAC") && report.contains("LC") && report.contains("mebx"));
        assertTrue(messages.analysisDetails(new Estimate(0, 95, Optional.empty(), Optional.of(refusal)))
                .startsWith(report + "\n"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "de", "fr", "it", "es", "pl", "nl", "ro", "hu", "cs", "zh-CN", "hi"})
    void explainsTheSupportedProfileWhenMp4TimedTextMetadataIsRefused(String language) {
        var messages = new Messages(Locale.forLanguageTag(language));
        var refusal = UnsupportedSourceException.forAdditionalTrack(new DetectedTrack("data", "", "mett"));
        String report = messages.conversionError(refusal);

        assertTrue(report.startsWith(messages.text("unsupported.mp4Mett") + "\n"));
        for (String identifier : List.of("MP4", "HEVC", "hvc1", "BT.709", "4:2:0", "AAC", "LC", "48 kHz", "mett")) {
            assertTrue(report.contains(identifier), () -> "Missing " + identifier + " for " + language);
        }
        assertTrue(messages.analysisDetails(new Estimate(0, 95, Optional.empty(), Optional.of(refusal)))
                .startsWith(report + "\n"));
    }

    @Test
    void keepsTheGenericRefusalWhenTheMettTagIsNotOnADataTrack() {
        var messages = new Messages(Locale.ENGLISH);
        var refusal = UnsupportedSourceException.forAdditionalTrack(new DetectedTrack("subtitle", "", "mett"));

        assertTrue(messages.conversionError(refusal).startsWith(messages.text("unsupported.ADDITIONAL_TRACK") + "\n"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "de", "fr", "it", "es", "pl", "nl", "ro", "hu", "cs", "zh-CN", "hi"})
    void explainsTheSupportedProfileWhenMp4SubtitlesAreRefused(String language) {
        var messages = new Messages(Locale.forLanguageTag(language));
        var refusal = UnsupportedSourceException.forAdditionalTrack(new DetectedTrack("subtitle", "mov_text", "tx3g"));
        String report = messages.conversionError(refusal);

        assertTrue(report.startsWith(messages.text("unsupported.mp4Tx3g") + "\n"));
        for (String identifier : List.of("MP4", "tx3g", "UTF-8", "H.264", "avc1", "AAC", "48 kHz", "mov_text")) {
            assertTrue(report.contains(identifier), () -> "Missing " + identifier + " for " + language);
        }
        assertTrue(messages.analysisDetails(new Estimate(0, 95, Optional.empty(), Optional.of(refusal)))
                .startsWith(report + "\n"));
    }

    @Test
    void keepsTheGenericRefusalForUnrelatedSubtitles() {
        var messages = new Messages(Locale.ENGLISH);
        var refusal = UnsupportedSourceException.forAdditionalTrack(new DetectedTrack("subtitle", "ass", ""));

        assertTrue(messages.conversionError(refusal).startsWith(messages.text("unsupported.ADDITIONAL_TRACK") + "\n"));
    }

    @Test
    void reportsOnlyTechnicalTrackIdentifiers() {
        var messages = new Messages(Locale.FRENCH);
        var refusal = UnsupportedSourceException.forAdditionalTrack(
                new DetectedTrack("data", "private label", "/home/alex/private.mov"));

        assertEquals("""
                Le fichier contient une piste supplémentaire à préserver. Inspecte la vidéo pour voir la liste des pistes.
                Piste détectée  ·  Type data  ·  Codec non renseigné  ·  Tag brut « non renseigné »""",
                messages.conversionError(refusal));
    }

    @Test
    void frenchUsesTheFrenchCatalog() {
        var messages = new Messages(Locale.FRENCH);

        assertEquals("Inspecter une vidéo…", messages.text("action.chooseVideo"));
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
    void presentsObservationCoverageAndPercentageInBothLanguages() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ROOT);
        var history = new Report(List.of(), 3, 0);

        assertEquals("Réglages observés…", french.text("history.open"));
        assertEquals("Observed settings…", english.text("history.open"));
        assertTrue(french.observedCoverage(history).contains("vidéo entière"));
        assertTrue(english.observedCoverage(history).contains("Attempts excluded  3"));
        assertEquals("12,5 %", french.observedGain(new BigDecimal("12.5")));
        assertEquals("12.5%", english.observedGain(new BigDecimal("12.5")));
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
        assertTrue(french.qualityHelp().contains("contrôle séparément les écarts de couleur"));
        assertTrue(french.qualityHelp().contains("comparaison pixel à pixel"));
        assertTrue(english.qualityHelp().contains("5th percentile"));
        assertTrue(english.qualityHelp().contains("checks differences in image colour"));
        assertTrue(english.qualityHelp().contains("smaller output"));
        assertNotEquals(french.text("conversion.targetHelp"), english.text("conversion.targetHelp"));
    }

    @Test
    void reportsEstimatedVideoSizeAndObservedCostsWithTheRightScopeInBothLanguages() {
        var estimate = new Estimate(0, 95, Optional.of(new Av1Analysis(26, new BigDecimal("96.123"),
                OptionalLong.of(1536 * 1024), 16 * 1024 * 1024, true, List.of(
                        new StageCost(ConversionStage.VALIDATING, Duration.ofMillis(120), OptionalLong.empty()),
                        new StageCost(ConversionStage.SAMPLING, Duration.ofMillis(2700), OptionalLong.of(2048))))),
                Optional.empty());
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ROOT);

        String report = french.analysisDetails(estimate);
        assertTrue(report.startsWith("Cible atteinte sur les extraits.\n"
                + "Score VMAF sur extraits  96,123 points  ·  Cible VMAF  95 points\n"));
        assertTrue(report.contains("Taille vidéo estimée hors audio  1,5 Mio"));
        assertTrue(report.contains("Recherche sur extraits  ·  0:00:02,700  ·  Temporaires, maximum observé  2 Kio"));
        assertTrue(report.contains("Indisponible"));
        assertFalse(report.contains("Vidéo AV1 vérifiée enregistrée"));
        assertFalse(report.contains("Passage le moins bien noté"));
        assertFalse(report.contains("À examiner"));
        assertTrue(english.analysisDetails(estimate).contains("Estimated video size excluding audio  1.5 MiB"));
    }

    @Test
    void distinguishesEachExcerptOutcomeAndTotalsOnlyRowsWithAnMkvRange() {
        var atTarget = new Av1Analysis(26, new BigDecimal("96.10"), OptionalLong.of(1024), 8000, true, List.of(),
                new MkvSizeEstimate.Range(1280, 1536, 2048));
        var belowTarget = new Av1Analysis(14, new BigDecimal("97.85"), OptionalLong.of(8096), 8000, false, List.of(),
                MkvSizeEstimate.Unavailable.SAMPLE_BELOW_TARGET);
        var noSize = new Av1Analysis(26, new BigDecimal("95.20"), OptionalLong.empty(), 8000, true, List.of());
        var error = new IOException("Example failed inspection");
        var failure = new Estimate(3, 95, Optional.empty(), Optional.of(error));
        var english = new Messages(Locale.ROOT);
        var french = new Messages(Locale.FRENCH);
        var unsupported = new Estimate(4, 95, Optional.empty(),
                Optional.of(UnsupportedSourceException.forPixelFormat("yuv422p10le")));
        var estimates = List.of(new Estimate(0, 95, Optional.of(atTarget), Optional.empty()),
                new Estimate(1, 99, Optional.of(belowTarget), Optional.empty()),
                new Estimate(2, 95, Optional.of(noSize), Optional.empty()), failure, unsupported);

        assertEquals("""
                Excerpt analysis complete. At target  2  ·  Below target  1  ·  Unsupported sources  1  ·  Analysis failures  1
                Estimated MKV total  1.25 KiB–2 KiB  ·  Rows covered  1/5""",
                english.analysisSummary(estimates));
        assertEquals("Cible atteinte", french.analysisStatus(estimates.getFirst()));
        assertEquals("Sous la cible", french.analysisStatus(estimates.get(1)));
        assertEquals("Échec de l’analyse", french.analysisStatus(failure));
        assertEquals("Source incompatible", french.analysisStatus(unsupported));
        assertEquals("""
                Analyse sur extraits terminée. Sources incompatibles  1
                Total MKV estimé  Indisponible  ·  Lignes couvertes  0/1""",
                french.analysisSummary(List.of(unsupported)));
        assertEquals("Cible atteinte\n1,25 Kio à 2 Kio", french.analysisCell(estimates.getFirst()));
        assertEquals("Sous la cible\nIndisponible", french.analysisCell(estimates.get(1)));
        assertTrue(french.analysisDetails(estimates.getFirst()).contains("Taille MKV estimée  1,25 Kio à 2 Kio"));
        assertTrue(english.analysisDetails(estimates.get(1)).contains("falls below the target"));
        assertTrue(french.analysisDetails(estimates.get(1))
                .contains("Score VMAF sur extraits  97,85 points  ·  Cible VMAF  99 points"));
        assertTrue(english.analysisDetails(estimates.get(2)).contains("size excluding audio  Unavailable"));
        assertTrue(english.analysisDetails(failure).contains("The analysis failed.\n\nExample failed inspection"));
    }

    @Test
    void presentsEachUnavailableMkvReasonWhileKeepingTheExcerptScore() {
        var messages = new Messages(Locale.ROOT);
        for (var reason : MkvSizeEstimate.Unavailable.values()) {
            var result = new Av1Analysis(26, new BigDecimal("96.10"), OptionalLong.of(1024), 8000, true, List.of(), reason);
            var row = new Estimate(0, 95, Optional.of(result), Optional.empty());
            String description = messages.analysisDetails(row);
            assertTrue(description.contains("Estimated MKV size  Unavailable"));
            assertTrue(description.contains(messages.text("analysis.mkv.reason." + reason.name())));
            assertTrue(description.contains("Estimated video size excluding audio  1 KiB"));
            assertTrue(description.contains("VMAF score on excerpts  96.1 points"));
        }
    }

    @Test
    void presentsBudgetLimitedAnalysisAlongsideMeasuredResultsAndRefusals() {
        var partial = new Estimate(0, 95, Optional.empty(),
                Optional.of(new AnalysisBudgetExceededException("Synthetic budget limit")));
        var measured = new Av1Analysis(26, new BigDecimal("96.1"), OptionalLong.of(1024), 8000, true,
                List.of(), new MkvSizeEstimate.Range(1280, 1536, 2048), Optional.empty(), true);
        var bounded = new Estimate(1, 95, Optional.of(measured), Optional.empty());
        var refused = new Estimate(2, 95, Optional.empty(),
                Optional.of(UnsupportedSourceException.forPixelFormat("yuv444p")));
        var messages = new Messages(Locale.FRENCH);

        assertEquals("Analyse partielle\nIndisponible", messages.analysisCell(partial));
        String partialDetail = messages.analysisDetails(partial);
        assertTrue(partialDetail.contains(messages.text("analysis.budget")));
        assertTrue(partialDetail.contains(messages.text("analysis.unmeasured")));
        assertTrue(partialDetail.contains(messages.text("analysis.boundedScope")));
        assertFalse(partialDetail.contains("Synthetic budget limit"));
        assertTrue(messages.analysisDetails(bounded).startsWith(messages.text("analysis.boundedScope")));
        assertTrue(messages.analysisDetails(bounded).contains("96,1 points"));
        String summary = messages.analysisSummary(List.of(partial, bounded, refused));
        assertTrue(summary.contains(messages.format("analysis.count.PARTIAL", 1)));
        assertTrue(summary.contains(messages.format("analysis.count.UNSUPPORTED", 1)));
        assertTrue(summary.contains(messages.format("analysis.mkv.summary", "1,25 Kio à 2 Kio", 1, 3)));
    }

    @Test
    void roundsMkvBoundsOutwardAndTotalsLargeEstimatesWithoutOverflow() {
        var messages = new Messages(Locale.ROOT);
        var small = new Av1Analysis(26, new BigDecimal("96.10"), OptionalLong.empty(), 4000, true, List.of(),
                new MkvSizeEstimate.Range(1025, 1026, 1027));
        var smallRow = new Estimate(0, 95, Optional.of(small), Optional.empty());
        assertEquals("Target met\n1 KiB–1.01 KiB", messages.analysisCell(smallRow));

        var large = new Av1Analysis(26, new BigDecimal("96.10"), OptionalLong.empty(), Long.MAX_VALUE, true, List.of(),
                new MkvSizeEstimate.Range(Long.MAX_VALUE - 2, Long.MAX_VALUE - 1, Long.MAX_VALUE));
        var aggregate = List.of(new Estimate(0, 95, Optional.of(large), Optional.empty()),
                new Estimate(1, 95, Optional.of(large), Optional.empty()));
        assertTrue(messages.analysisSummary(aggregate).contains("15.99 EiB–16 EiB  ·  Rows covered  2/2"));
    }

    @Test
    void reportsTheDetectedPixelFormatWithTheSupportedFormatInAnalysisAndConversion() {
        var unsupported = UnsupportedSourceException.forPixelFormat("yuv444p10le");
        var estimate = new Estimate(0, 95, Optional.empty(), Optional.of(unsupported));
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ENGLISH);

        String report = french.analysisDetails(estimate);
        assertTrue(report.startsWith("Format de pixels détecté  yuv444p10le"));
        assertTrue(report.contains("4:2:2 en 10 bits"));
        assertTrue(report.contains("VMAF et taille estimée  indisponibles"));
        assertTrue(english.conversionError(unsupported).contains("Detected pixel format  yuv444p10le"));
        assertTrue(english.conversionError(UnsupportedSourceException.forPixelFormat("")).contains(
                "The detected value is unavailable"));
    }

    @Test
    void showsTheVideoLookAndSelectedLutNameInTheSavedBatchSummary() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ENGLISH);
        var plan = new BatchPlan(List.of());
        var original = new Snapshot(UUID.randomUUID(), plan, 95, List.of(), false);
        var lut = new VideoTreatment.Lut(Path.of("looks", "Sony {2026}.cube").toAbsolutePath(), "0".repeat(64));
        var treated = new Snapshot(UUID.randomUUID(), plan, 95, List.of(), false, AudioMode.AUTO,
                new VideoTreatment(Optional.of(lut)));

        assertTrue(french.savedBatchSettings(original).endsWith("Rendu d’origine"));
        assertTrue(english.savedBatchSettings(original).endsWith("Original look"));
        assertTrue(french.savedBatchSettings(treated).endsWith("LUT Rec.709 · Sony {2026}.cube"));
        assertTrue(english.savedBatchSettings(treated).endsWith("Rec.709 LUT · Sony {2026}.cube"));
        assertFalse(french.savedBatchSettings(treated).contains(lut.path().toString()));
    }

    @Test
    void showsTheActualCostsAlongsideFullVideoEvidenceWhenRecorded() {
        var receipt = new PublicationReceipt("vmaf", "vmaf_v0.6.1", Coverage.FULL_FILE, 50, 50,
                Map.of(MediaCheck.READABILITY, CheckResult.PASSED, MediaCheck.DIMENSIONS, CheckResult.PASSED,
                        MediaCheck.TIMELINE, CheckResult.PASSED, MediaCheck.COLOR, CheckResult.PASSED,
                        MediaCheck.TRACKS, CheckResult.PASSED),
                new PublicationReceipt.Recipe(AudioMode.COPY, false, Optional.of("svt-av1-420-lp4-v1"), OptionalInt.of(8)));
        var result = new Av1ConversionResult(Path.of("candidate.mkv"), 95, 32, Optional.of(new BigDecimal("96.1")),
                20000, 10000, Optional.empty(), false, Optional.empty(), Optional.empty(),
                List.of(new StageCost(ConversionStage.VERIFYING, Duration.ofSeconds(2), OptionalLong.of(16384))),
                Optional.of(new ChromaReport(50, BigDecimal.valueOf(40), BigDecimal.valueOf(41), BigDecimal.valueOf(20))),
                Optional.of(receipt));

        String report = new Messages(Locale.ROOT).conversionResult(result);
        assertTrue(report.contains("Full-video VMAF score  96.1 points"));
        assertTrue(report.contains("Full proof · vmaf_v0.6.1 · 50/50 frames · media checks passed"));
        assertTrue(report.contains("Full-video verification  ·  0:00:02.000  ·  Maximum observed temporary size  16 KiB"));
    }

    @Test
    void aboutReportShowsPackageVersionRuntimeAndExternalToolRequirements() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ROOT);

        String report = french.about("0.1.0", Optional.empty(), "25.0.2+10", "Windows 11", "amd64");

        assertTrue(report.contains("Slimdeo  0.1.0"));
        assertTrue(report.contains("25.0.2+10  ·  Windows 11 amd64"));
        assertTrue(report.contains("FFmpeg et ffprobe sur le PATH"));
        assertTrue(english.about("0.1.0", Optional.empty(), "25.0.2+10", "Linux", "amd64").contains("libvmaf"));
    }

    @Test
    void showsTheCompleteRevisionForThePackagedBuildInEveryCatalog() {
        String revision = "f8381337656fe66aac426bef8b27ad2ce04ca811";
        for (Locale locale : DesktopLanguages.available()) {
            var messages = new Messages(locale, true);
            String report = messages.about("0.1.7", Optional.of(revision), "25", "Linux", "amd64");
            assertTrue(report.contains("0.1.7"), locale::toLanguageTag);
            assertTrue(report.lines().anyMatch(line -> line.endsWith(revision)), locale::toLanguageTag);
            assertFalse(messages.about("0.1.7", Optional.empty(), "25", "Linux", "amd64").contains(revision));
        }
    }

    @Test
    void tellsPackagedUsersToReinstallSlimdeoWhenItsVideoToolsAreUnavailable() {
        var missing = new EncodingToolStatus(Optional.empty(), Optional.empty(), false, false);
        var invalid = new ConversionPreflightException(ConversionPreflightException.Reason.TOOL_CHECK_FAILED,
                new IOException("Unrecognised ffmpeg version report"));
        var noInspection = new VideoInspectionException(VideoInspectionException.Reason.PROBE_UNAVAILABLE);
        var french = new Messages(Locale.FRENCH, true);
        var english = new Messages(Locale.ENGLISH, true);

        assertTrue(french.toolsStatus(missing).contains("Réinstalle Slimdeo"));
        assertTrue(english.toolsStatus(missing).contains("Reinstall Slimdeo"));
        assertFalse(french.toolsStatus(missing).contains("PATH"));
        assertTrue(french.about("0.1.0", Optional.empty(), "25", "Windows 11", "amd64").contains("inclut les outils vidéo"));
        assertFalse(french.about("0.1.0", Optional.empty(), "25", "Windows 11", "amd64").contains("PATH"));
        assertEquals(french.inspectionError(noInspection), french.conversionError(invalid));
        assertFalse(french.conversionError(invalid).contains("ffmpeg"));
        assertTrue(french.toolsError(invalid.getCause()).contains("Unrecognised ffmpeg version report"));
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
        for (var reason : ScanIssue.Reason.values()) {
            var issue = new ScanIssue(Path.of("Vacances {2026}"), reason);
            assertTrue(french.importIssue(issue).contains("Vacances {2026}"), reason.name());
            assertNotEquals(english.importIssue(issue), french.importIssue(issue), reason.name());
        }
    }

    @Test
    void batchUpdatesShowThePhaseAndTheReasonForAFailedRow() {
        var french = new Messages(Locale.FRENCH);
        var running = new Update(0, State.RUNNING, Optional.of(ConversionStage.VERIFYING), Optional.empty(), Optional.empty());
        var conflict = new Update(1, State.CONFLICT, Optional.empty(), Optional.empty(),
                Optional.of(new FileAlreadyExistsException("sortie.mkv")));
        var pending = new Update(2, State.NOT_RUN, Optional.empty(), Optional.empty(), Optional.empty());

        assertEquals("Vérification de la vidéo entière…", french.batchUpdate(running));
        assertTrue(french.batchUpdate(conflict).startsWith("Le chemin de sortie était déjà occupé."));
        assertTrue(french.batchUpdate(conflict).contains("Slimdeo a conservé le fichier ou le dossier présent."));
        assertFalse(french.batchUpdate(conflict).contains("supprimé"));
        assertEquals("En attente", french.batchUpdate(pending));
    }

    @Test
    void distinguishesSavedPublicationAndAnInterruptedRecoveryWithoutEvidence() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ENGLISH);
        var archived = new Update(0, State.PUBLISHED, Optional.empty(), Optional.empty(), Optional.empty());
        var pendingRecovery = new Update(1, State.INTERRUPTED, Optional.empty(), Optional.empty(),
                Optional.of(new ConversionPreflightException(ConversionPreflightException.Reason.DESTINATION_UNAVAILABLE)));

        assertEquals("Non vérifiée", french.batchStatus(archived));
        assertTrue(french.batchUpdate(archived).startsWith("Le lot indique que la sortie a été enregistrée."));
        assertTrue(french.batchUpdate(archived).contains("Son état actuel reste à vérifier."));
        assertTrue(english.batchUpdate(pendingRecovery).startsWith("Slimdeo is waiting to verify the output"));
        assertTrue(english.batchUpdate(pendingRecovery).contains("Final output size and VMAF score are unavailable"));
        assertFalse(english.batchUpdate(pendingRecovery).contains("as saved"));
    }

    @Test
    void publishedOutputStatusPrecedesTheHistoricalMeasurements() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ENGLISH);
        var result = new Av1ConversionResult(Path.of("export.mkv"), 95, 30, Optional.of(BigDecimal.valueOf(98)),
                2048, 1024, Optional.empty(), false);

        for (var status : PublishedOutputStatus.values()) {
            var update = new Update(0, State.PUBLISHED, Optional.empty(), Optional.of(result), Optional.empty(),
                    OptionalDouble.empty(), OptionalInt.empty(), Optional.of(status));
            String expected = switch (status) {
                case MATCHES -> "Enregistrée";
                case MISSING -> "Sortie absente";
                case REPLACED -> "Sortie modifiée";
                case UNAVAILABLE -> "Inaccessible";
            };
            assertEquals(expected, french.batchStatus(update));
            String expectedEnglish = switch (status) {
                case MATCHES -> "Saved";
                case MISSING -> "Output missing";
                case REPLACED -> "Output changed";
                case UNAVAILABLE -> "Inaccessible";
            };
            assertEquals(expectedEnglish, english.batchStatus(update));
            String fr = french.batchUpdate(update);
            String en = english.batchUpdate(update);
            assertTrue(fr.contains("Score VMAF enregistré  98 points"));
            assertTrue(fr.contains("Couverture de la preuve complète inconnue"));
            if (status == PublishedOutputStatus.MATCHES) {
                assertTrue(fr.startsWith("Slimdeo a enregistré une vidéo plus légère"));
                assertFalse(fr.contains("Mesures enregistrées lors de la conversion"));
            } else {
                assertTrue(fr.contains("Mesures enregistrées lors de la conversion"));
                assertTrue(en.contains("Measurements recorded during conversion"));
                assertFalse(fr.contains("La sortie a été refusée"));
                assertFalse(fr.contains("Slimdeo a enregistré une vidéo plus légère"));
            }
        }
    }

    @Test
    void restoredFailuresShowTheirLocalizedReasonAndStep() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ENGLISH);
        for (var reason : ConversionFailure.Reason.values()) {
            var failure = ConversionFailure.fromIssue("FAILURE:VERIFYING:" + reason.name()).orElseThrow();
            var update = new Update(0, State.FAILED, Optional.empty(), Optional.empty(), Optional.of(failure));

            assertTrue(french.batchUpdate(update).contains("Étape  Vérification intégrale"));
            assertTrue(english.batchUpdate(update).contains("Step  Full-video verification"));
            assertFalse(english.batchUpdate(update).contains(reason.name()));
        }
        var timeout = ConversionFailure.fromIssue("FAILURE:ENCODING:TIMEOUT").orElseThrow();
        assertEquals("Cette étape a dépassé le temps imparti.\nÉtape  Encodage", french.conversionError(timeout));
    }

    @Test
    void showsTheMeasuredFractionAndAttemptOnlyWhenAvailable() {
        var french = new Messages(Locale.FRENCH);
        var measured = new Update(0, State.RUNNING, Optional.of(ConversionStage.ENCODING), Optional.empty(),
                Optional.empty(), OptionalDouble.of(0.479), OptionalInt.of(2));
        var unmeasured = new Update(0, State.RUNNING, Optional.of(ConversionStage.VERIFYING), Optional.empty(), Optional.empty());

        assertTrue(french.phaseProgress(measured).contains("Tentative 2"));
        assertTrue(french.phaseProgress(measured).contains("47"));
        assertTrue(new Messages(Locale.ENGLISH).phaseProgress(measured).contains("47%"));
        assertFalse(french.phaseProgress(unmeasured).contains("%"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "de", "fr", "it", "es", "pl", "nl", "ro", "hu", "cs", "zh-CN", "hi"})
    void displaysNativeAttemptInEveryLanguage(String language) {
        var messages = new Messages(Locale.forLanguageTag(language));
        var invocation = new EncoderInvocation(Encoder.AMF, OptionalInt.of(160));
        var update = new Update(0, State.RUNNING, Optional.of(ConversionStage.ENCODING), Optional.empty(),
                Optional.empty(), OptionalDouble.empty(), OptionalInt.of(2), Optional.empty(), Optional.empty(),
                Optional.of(new AttemptDetails(3, Optional.of(invocation))));
        String status = messages.phaseProgress(update);
        assertTrue(status.contains("av1_amf (Q index 160)"), status);
        assertTrue(status.contains("/"), status);
        assertFalse(status.contains("CRF"), status);
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "de", "fr", "it", "es", "pl", "nl", "ro", "hu", "cs", "zh-CN", "hi"})
    void displaysExecutionTimingAndUnknownEtaInEveryLanguage(String language) {
        var messages = new Messages(Locale.forLanguageTag(language));
        var elapsed = Duration.ofSeconds(12);
        var timing = new ExecutionTiming(elapsed.multipliedBy(3), elapsed.multipliedBy(2), elapsed,
                elapsed, ExecutionTiming.Activity.NO_RECENT_PROGRESS, Optional.empty(), true);
        String status = ExecutionTimingText.describe(messages, "phase", Optional.of(timing));
        assertTrue(status.contains("0:00:12"));
        assertTrue(status.contains("0:00:24"));
        assertTrue(status.contains("0:00:36"));
        assertTrue(status.contains(messages.text("batch.progress.etaUnknown")));
        assertTrue(status.contains(messages.format("batch.progress.noRecent", "0:00:12")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "de", "fr", "it", "es", "pl", "nl", "ro", "hu", "cs", "zh-CN", "hi"})
    void describesPendingOperationWithoutClaimingItsCause(String language) {
        var messages = new Messages(Locale.forLanguageTag(language));
        var elapsed = Duration.ofSeconds(12);
        var kinds = cernunos.slimdeo.application.execution.WorkerWait.Kind.values();
        var keys = List.of("pendingMetadata", "pendingOpen", "pendingRead", "pendingNative");
        for (int index = 0; index < kinds.length; index++) {
            var pending = new cernunos.slimdeo.application.execution.WorkerWait.Pending(kinds[index], elapsed);
            var timing = new ExecutionTiming(elapsed, elapsed, elapsed, elapsed,
                    ExecutionTiming.Activity.NO_RECENT_PROGRESS, Optional.empty(), true, Optional.of(pending));
            String status = ExecutionTimingText.describe(messages, "phase", Optional.of(timing));
            assertTrue(status.contains(messages.text("batch.progress." + keys.get(index))), status);
            assertTrue(status.contains(messages.format("batch.progress.noRecent", "0:00:12")), status);
            assertTrue(status.contains(messages.text("batch.progress.etaUnknown")), status);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "de", "fr", "it", "es", "pl", "nl", "ro", "hu", "cs", "zh-CN", "hi"})
    void displaysMeasuredFingerprintProgressInEveryLanguage(String language) {
        var messages = new Messages(Locale.forLanguageTag(language));
        var read = new ReadProgress(1024, 2048, Duration.ofSeconds(1));
        var update = new Update(0, State.RUNNING, Optional.of(ConversionStage.VALIDATING), Optional.empty(),
                Optional.empty(), read.fraction(), OptionalInt.empty(), Optional.empty(), Optional.of(read));
        String status = messages.phaseProgress(update);
        assertTrue(status.contains("SHA-256"));
        assertTrue(status.contains(messages.fileSize(read.bytesRead())));
        assertTrue(status.contains(messages.fileSize(read.expectedBytes())));
        assertTrue(status.contains(messages.formatDuration(read.elapsed())));
    }

    @Test
    void translatesEverySpecificMediaRefusalAndExplainsTimecodeInTheResult() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ENGLISH);
        for (var reason : UnsupportedSourceException.Reason.values()) {
            var failure = new UnsupportedSourceException(reason, null);
            assertFalse(french.conversionError(failure).isBlank(), reason.name());
            assertNotEquals(english.conversionError(failure), french.conversionError(failure), reason.name());
        }
        var timecode = new UnsupportedSourceException(UnsupportedSourceException.Reason.TIMECODE_TRACK, null);
        assertTrue(french.conversionError(timecode).contains("piste de timecode"));
    }

    @Test
    void distinguishesRotatedMp4ProfileAndGeometryFromUnqualifiedFrameMetadata() {
        var french = new Messages(Locale.FRENCH);
        var profile = new UnsupportedSourceException(UnsupportedSourceException.Reason.MP4_DISPLAY_PROFILE, null);
        var matrix = new UnsupportedSourceException(UnsupportedSourceException.Reason.MP4_DISPLAY_MATRIX, null);
        var frames = new UnsupportedSourceException(UnsupportedSourceException.Reason.UNSUPPORTED_VIDEO_FRAME_METADATA, null);

        assertTrue(french.conversionError(profile).contains("colorimétrie BT.709 ou non déclarée"));
        assertTrue(french.conversionError(matrix).contains("rotation ou du recadrage de ce MP4"));
        assertTrue(french.conversionError(frames).contains("Certaines images"));
    }

    @Test
    void reportsTheTrackInventoryAndDeclaredColorInTheInspector() {
        var data = new VideoInfo.Track(OptionalInt.empty(), "data", "", "tmcd", "", OptionalInt.empty(),
                OptionalInt.empty(), "", OptionalInt.empty(), Optional.empty(), Optional.empty());
        var details = new VideoInfo.Details("High", Optional.of(BigDecimal.valueOf(50)), "progressive", "", "bt709",
                "", "tv", "", new VideoInfo.DisplayData(List.of(), OptionalInt.empty(), List.of()), List.of(data), 0);
        var video = new VideoInfo("h264", 3840, 2160, "yuv420p", Optional.of(Duration.ofSeconds(2)), 1000,
                Optional.of(details));
        String report = new Messages(Locale.FRENCH).videoInformation(video);

        assertTrue(report.contains("50 images/s"));
        assertTrue(report.contains("Transfert bt709"));
        assertTrue(report.contains("Données  Tag de codec tmcd"));
        assertFalse(report.contains("Rotation déclarée"));
    }

    @Test
    void showsTheDeclaredMatrixAndIndexedTrackPropertiesInTheInspector() {
        var audio = new VideoInfo.Track(OptionalInt.of(1), "audio", "aac", "mp4a", "LC", OptionalInt.of(2),
                OptionalInt.of(48000), "stereo", OptionalInt.empty(), Optional.empty(), Optional.empty());
        var display = new VideoInfo.DisplayData(List.of("Display Matrix"), OptionalInt.of(-90),
                List.of(0, 65536, 0, -65536, 0, 0, 0, 0, 1 << 30));
        var details = new VideoInfo.Details("High", Optional.empty(), "progressive", "bt709", "bt709", "bt709",
                "tv", "1:1", display, List.of(audio), 0);
        var video = new VideoInfo("h264", 1920, 1080, "yuv420p", Optional.empty(), 1000, Optional.of(details));
        String report = new Messages(Locale.FRENCH).videoInformation(video);

        assertTrue(report.contains("Dimensions encodées  1920 × 1080"));
        assertTrue(report.contains("Rotation déclarée  -90°"));
        assertTrue(report.contains("Dimensions après rotation  1080 × 1920"));
        assertTrue(report.contains("Rapport largeur/hauteur du pixel  1:1"));
        assertTrue(report.contains("Matrice d’affichage déclarée\n  [0, 65536, 0]\n  [-65536, 0, 0]\n  [0, 0, 1073741824]"));
        assertTrue(report.contains("Piste 1 · Audio  aac · Tag de codec mp4a · Profil  LC · 2 canaux · Disposition stereo"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"fr", "de"})
    void showsTheTransferDeclarationsAndTheSameRefusalInTheInspectorAndBatch(String language) {
        var messages = new Messages(Locale.forLanguageTag(language));
        var details = new VideoInfo.Details("Main", Optional.empty(), "progressive", "bt709", "bt709", "bt709",
                "tv", "1:1", new VideoInfo.DisplayData(List.of(), OptionalInt.empty(), List.of()), List.of(), 0);
        var video = new VideoInfo("hevc", 1920, 1080, "yuv420p", Optional.empty(), 1000, Optional.of(details));
        var conflict = new ColorTransferConflict(Transfer.BT709, Transfer.SRGB);
        var refusal = new UnsupportedSourceException(UnsupportedSourceException.Reason.MP4_TRANSFER_CONFLICT, null);
        String report = messages.videoInformation(video.withColorTransferConflict(Optional.of(conflict)));
        String decision = messages.conversionError(refusal);

        String mp4 = language.equals("de") ? "Übertragungsfunktion des MP4-Containers" : "Transfert couleur du conteneur MP4";
        String hevc = language.equals("de") ? "Übertragungsfunktion des HEVC-Bitstroms" : "Transfert couleur du flux HEVC";
        String transferConflict = mp4 + "  BT.709\n" + hevc + "  IEC 61966-2-1 (sRGB)\n" + decision;
        assertTrue(report.contains(transferConflict));
        assertTrue(report.lines().limit(3).anyMatch(line -> line.startsWith(mp4)));
        assertTrue(decision.contains("BT.709") && decision.contains("sRGB"));
        assertFalse(messages.videoInformation(video).contains(mp4));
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
    void clearsPendingReportStatusOnWriteFailureAndNamesTheSavedReport() {
        var french = new Messages(Locale.FRENCH);
        var dialogs = new BatchDialogs(null, french);
        var status = new ArrayList<>(List.of(french.text("batch.report.exporting")));
        var errors = new ArrayList<String>();

        dialogs.showExportFailure(true, new BatchStoreException(BatchStoreException.Reason.WRITE_FAILED), status::add, errors::add);

        assertEquals("", status.getLast());
        assertTrue(errors.getFirst().contains("dossier local"));
        assertTrue(dialogs.reportExportError(new FileAlreadyExistsException("rapport.json")).contains("nouveau nom"));
        assertTrue(french.format("batch.report.exported", "rapport.json").endsWith("rapport.json."));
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
        var update = new Update(0, State.REJECTED, Optional.empty(), Optional.of(result), Optional.empty());

        var report = french.batchUpdate(update).lines().toList();

        assertEquals("Non enregistrée", french.batchStatus(update));
        assertEquals("Non enregistrées", french.text("batch.filter.REJECTED"));
        assertEquals("Sorties non enregistrées 18", french.format("batch.results.outcome.REJECTED", 18));
        assertEquals("La sortie a été refusée, car le score VMAF est inférieur à la cible choisie.", report.getFirst());
        assertTrue(report.contains("Étape  Vérification intégrale"));
        assertTrue(report.contains("Cible VMAF  99 points"));
        assertTrue(report.contains("Score VMAF sur toute la vidéo  98,997 points"));
    }

    @Test
    void distinguishesObservationGroupsByTheirChecksInBothLanguages() {
        var source = new VideoProfile("h264", 320, 180, "yuv420p", "High", "25", "bt709", "bt709", "bt709", "tv");
        var historical = new RecipeGroup(source, "svt-av1-v1", 38, 8, "8.1.4", "8.1.4", "vmaf", "v0.6.1",
                AudioMode.AUTO, ProofPolicy.HISTORICAL);
        var current = new RecipeGroup(source, "svt-av1-v1", 38, 8, "8.1.4", "8.1.4", "vmaf", "v0.6.1",
                AudioMode.AUTO, ProofPolicy.CHROMA_CHECKED);
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ENGLISH);

        assertEquals("Historiques", french.observedProofPolicy(historical));
        assertEquals("Avec couleur", french.observedProofPolicy(current));
        assertEquals("Historical", english.observedProofPolicy(historical));
        assertEquals("With colour", english.observedProofPolicy(current));
        assertTrue(french.observedDetails(historical).contains("Contrôles historiques  VMAF intégral"));
        assertTrue(english.observedDetails(current).contains("Also measures differences in image colour"));
    }

    @Test
    void distinguishesMissingAndInsufficientColourEvidenceFromChangedColourTags() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ENGLISH);
        var score = Optional.of(BigDecimal.valueOf(99));
        var missing = new Av1ConversionResult(Path.of("candidate.mkv"), 97, 14, score,
                2048, 1024, Optional.of("CHROMA_NOT_VERIFIED"), false);
        var colour = new ChromaReport(125, new BigDecimal("45.25"), new BigDecimal("19.999999"),
                BigDecimal.valueOf(20));
        var below = new Av1ConversionResult(Path.of("candidate.mkv"), 97, 14, score,
                2048, 1024, Optional.of("CHROMA_BELOW_THRESHOLD"), false, Optional.empty(), Optional.empty(),
                List.of(), Optional.of(colour));
        var tagsChanged = new Av1ConversionResult(Path.of("candidate.mkv"), 97, 14, Optional.empty(),
                2048, 1024, Optional.of("COLOR_CHANGED"), false);

        assertEquals("La sortie a été refusée, car les couleurs des images n’ont pas pu être comparées sur toute la vidéo.",
                french.conversionResult(missing).lines().findFirst().orElseThrow());
        assertEquals("Output rejected because image colours could not be compared over the entire video.",
                english.conversionResult(missing).lines().findFirst().orElseThrow());
        assertEquals("La sortie a été refusée, car les écarts de couleur entre la référence et la sortie dépassent la limite admise.",
                french.conversionResult(below).lines().findFirst().orElseThrow());
        assertEquals("Output rejected because differences in image colour exceeded the allowed limit.",
                english.conversionResult(below).lines().findFirst().orElseThrow());
        assertTrue(french.conversionResult(below).contains("Score VMAF sur toute la vidéo  99 points"));
        assertTrue(french.conversionResult(below).contains(
                "Contrôle des couleurs  Écarts supérieurs à la limite · 125 images comparées"));
        assertTrue(french.conversionResult(below).contains("Cb 45,25 dB · Cr 19,999999 dB · Minimum requis 20 dB"));
        assertFalse(french.conversionResult(missing).contains("Contrôle des couleurs  Réussi"));
        assertEquals("La sortie a été refusée, car les informations de couleur ont changé.",
                french.conversionResult(tagsChanged).lines().findFirst().orElseThrow());
    }

    @Test
    void explainsInTheBatchReportWhyAnAacCopyWasRejected() {
        var result = new Av1ConversionResult(Path.of("candidate.mkv"), 95, 32, Optional.empty(), 2048, 1024,
                Optional.of(PublicationDecision.AUDIO_COPY_NOT_VERIFIED.name()), false);
        var update = new Update(0, State.REJECTED, Optional.empty(), Optional.of(result), Optional.empty());
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ENGLISH);

        assertEquals("La sortie a été refusée, car Slimdeo n’a pas pu confirmer que la copie AAC préserve la piste, "
                        + "ses échantillons et leur synchronisation avec la vidéo.",
                french.batchUpdate(update).lines().findFirst().orElseThrow());
        assertEquals("Output rejected because Slimdeo could not confirm that the AAC copy preserves the track, "
                        + "the audio samples and their alignment with the video.",
                english.batchUpdate(update).lines().findFirst().orElseThrow());
    }

    @Test
    void distinguishesEqualAndLargerFilesWithoutClaimingSavings() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ENGLISH);
        var equal = new Av1ConversionResult(Path.of("candidate.mkv"), 95, 14,
                Optional.of(new BigDecimal("97.15")), 2048, 2048, Optional.of("NO_SIZE_GAIN"), false);
        var larger = new Av1ConversionResult(Path.of("candidate.mkv"), 95, 14,
                Optional.of(new BigDecimal("97.15")), 2048, 4096, Optional.of("NO_SIZE_GAIN"), true);

        String report = french.conversionResult(equal);
        assertTrue(report.startsWith("La sortie a été refusée, car le fichier converti et l’original ont la même taille."));
        assertTrue(report.contains("Original  2 Kio") && report.contains("Fichier converti  2 Kio"));
        assertTrue(report.contains("Slimdeo a supprimé le fichier temporaire de conversion."));
        assertFalse(report.contains("Gain de taille"));
        String otherReport = english.conversionResult(larger);
        assertTrue(otherReport.startsWith("Output rejected because the converted file is larger than the original."));
        assertTrue(otherReport.contains("Converted file  4 KiB (4,096 bytes)"));
        assertTrue(otherReport.contains("Some temporary files could not be cleaned up."));
        assertFalse(otherReport.contains("removed the temporary"));
    }

    @Test
    void distinguishesPartialEvidenceFromAnOlderReportWithUnavailableMeasurements() {
        var english = new Messages(Locale.ENGLISH);
        var passage = new PassageReport(new BigDecimal("95.62"), new BigDecimal("25.61"), Duration.ofSeconds(11),
                Duration.ofSeconds(1), 275, 25);
        var partial = new Av1ConversionResult(Path.of("candidate.mkv"), 95, 20, Optional.of(new BigDecimal("97.12")),
                2048, 1024, Optional.of("PARTIAL_VMAF_MEASUREMENT"), false, Optional.of(passage), Optional.empty());
        var older = new Av1ConversionResult(Path.of("old.mkv"), 95, 0, Optional.empty(),
                2048, 0, Optional.empty(), false);

        String partialReport = english.conversionResult(partial);
        assertTrue(partialReport.startsWith("Output rejected because the quality measurement could not confirm the entire video."));
        assertTrue(partialReport.contains("VMAF without confirmed full-video coverage  97.12 points"));
        assertFalse(partialReport.contains("Full-video VMAF score  97.12"));
        assertFalse(partialReport.contains("Lowest-rated passage"));
        assertFalse(partialReport.contains("Consider reviewing this passage"));
        String olderReport = english.conversionResult(older);
        assertTrue(olderReport.startsWith("Slimdeo saved the video."));
        assertTrue(olderReport.contains("Original  2 KiB (2,048 bytes)  ·  Converted file  Unavailable"));
        assertTrue(olderReport.contains("Full-video VMAF score  Unavailable"));
        assertFalse(olderReport.contains("Colour check"));
        assertFalse(olderReport.contains("File size saved"));
        assertFalse(olderReport.contains("CRF 0"));
    }

    @Test
    void showsTheMeasuredPassageAndActualOutputCodecWithLocalNumbers() {
        var french = new Messages(Locale.FRENCH);
        var english = new Messages(Locale.ROOT);
        var passage = new PassageReport(new BigDecimal("95.62"), new BigDecimal("96.452"), Duration.ofMillis(1200),
                Duration.ofSeconds(1), 30, 25);
        var colour = new ChromaReport(150, new BigDecimal("40.25"), new BigDecimal("40.5"), BigDecimal.valueOf(33));
        var result = new Av1ConversionResult(Path.of("conversion.mkv"), 97, 14,
                Optional.of(new BigDecimal("98.712")), 2000, 1000, Optional.empty(), false, Optional.of(passage),
                Optional.of("pcm_s24le"), List.of(), Optional.of(colour));

        assertTrue(french.conversionResult(result).contains("Score VMAF enregistré  98,712"));
        assertTrue(french.conversionResult(result).contains("Seuil des 5 % d’images les moins bien notées  95,62 points (5e percentile)"));
        assertTrue(french.conversionResult(result).contains("96,45 points VMAF  ·  0:00:01,200 à 0:00:02,200"));
        assertTrue(french.conversionResult(result).contains("La moyenne de ce passage est sous la cible de 97 points."));
        assertTrue(french.conversionResult(result).contains("La cible s’applique à la vidéo entière."));
        assertTrue(french.conversionResult(result).startsWith("Slimdeo a enregistré une vidéo plus légère qui atteint la cible VMAF."));
        assertTrue(english.conversionResult(result).contains("Its average is below the target of 97 points."));
        assertTrue(english.conversionResult(result).contains("The target applies to the whole video."));
        assertTrue(english.conversionResult(result).contains("Colour check  Passed · 150 frames compared"));
        assertTrue(english.conversionResult(result).contains("Cb 40.25 dB · Cr 40.5 dB · Required minimum 33 dB"));
        assertTrue(french.conversionResult(result).contains("Audio de sortie  PCM 24 bits"));
        assertTrue(english.conversionResult(result).contains("Output audio  24-bit PCM"));
        assertEquals("Passage from 0:00:01.200 to 0:00:02.200", english.passageRange(passage));
    }

    @Test
    void doesNotFlagAWindowExactlyAtTheTarget() {
        var french = new Messages(Locale.FRENCH);
        var sufficient = new PassageReport(new BigDecimal("95.62"), new BigDecimal("97.000"), Duration.ZERO,
                Duration.ofSeconds(1), 0, 25);
        var result = new Av1ConversionResult(Path.of("conversion.mkv"), 97, 14,
                Optional.of(new BigDecimal("98.712")), 2000, 1000, Optional.empty(), false, Optional.of(sufficient),
                Optional.empty());

        assertFalse(french.conversionResult(result).contains("À examiner"));
        assertTrue(french.conversionResult(result).startsWith("Slimdeo a enregistré une vidéo plus légère qui atteint la cible VMAF."));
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
    void translatesEveryInspectionFailureWithoutIncludingToolOutput() {
        var english = new Messages(Locale.ROOT);
        var french = new Messages(Locale.FRENCH);

        for (var reason : VideoInspectionException.Reason.values()) {
            var failure = new VideoInspectionException(reason);
            assertFalse(english.inspectionError(failure).isBlank(), reason.name());
            assertFalse(french.inspectionError(failure).isBlank(), reason.name());
        }

        var failure = new VideoInspectionException(VideoInspectionException.Reason.PROBE_REJECTED_INPUT,
                new java.io.IOException("/private/vidéo.mp4: Invalid data found when processing input"));
        assertEquals("ffprobe n’a pas pu lire ce fichier.", french.inspectionError(failure));
    }
}
