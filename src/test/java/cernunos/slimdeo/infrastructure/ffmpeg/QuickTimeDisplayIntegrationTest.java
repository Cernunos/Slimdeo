// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.PassagePreview.Position;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.ffprobe.FfprobeDiscovery;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;

import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.sha256;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class QuickTimeDisplayIntegrationTest {
    private static final BigDecimal TARGET = BigDecimal.valueOf(95);
    @TempDir
    Path directory;
    private TimedMetadataTestMedia media;
    private QuickTimeDisplayTestMedia display;

    @BeforeEach
    void initializeTestMedia() {
        media = new TimedMetadataTestMedia(directory);
        display = new QuickTimeDisplayTestMedia(directory);
    }

    @Test
    void normalPreviewPublishesASmallerVideoThatDisplaysUprightWithoutRotationMetadata() throws Exception {
        Path source = display.source("rotation et recadrage.mov");
        byte[] sourceDigest = sha256(source);
        var files = new LocalBatchFiles();
        var request = new BatchRequest(List.of(source), List.of(), Optional.empty(), false, "-av1").withContentSearch(true);
        var plan = new PlanAv1Batch(files, new FfprobeDiscovery()).plan(request);
        var entry = plan.entries().getFirst();
        var converter = media.converter();
        assertTrue(entry.ready(), entry::toString);
        var analysis = new AnalyzeAv1Batch(converter, files).analyze(plan, 95, AudioMode.AUTO, ignored -> { }).getFirst();
        assertTrue(analysis.error().isEmpty(), analysis::toString);
        assertTrue(analysis.analysis().orElseThrow().reachesSampleTarget(), analysis::toString);
        Path destination = entry.destination().orElseThrow();
        assertFalse(Files.exists(destination));

        var result = converter.convert(source, destination, 95, AudioMode.AUTO, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertTrue(Files.size(destination) < Files.size(source));
        assertEquals(Optional.of("flac"), result.outputAudioCodec());
        assertArrayEquals(sourceDigest, sha256(source));
        display.assertGeometryAndTimestamps(source, destination);
        assertProof(source, destination, result);
        assertDisplayedPassage(source, destination, result);
        assertRejectsLandscapeReplacement(source, destination);
        assertNoWorkspace();
    }

    private void assertProof(Path source, Path destination, Av1ConversionResult result) throws Exception {
        try (var archive = media.readArchive(destination)) {
            media.assertArchive(source, archive, "source-quicktime-moov.movbox");
        }
        assertEquals(media.audioHash(source, "-af", "atrim=end_sample=52920"), media.audioHash(destination));
        var verified = new FfmpegAv1Verifier().verify(source, destination, Files.createDirectory(directory.resolve("preuve")),
                AudioMode.AUTO);
        assertEquals(PublicationDecision.ELIGIBLE, PublicationPolicy.assess(QualityTarget.VMAF_95, verified));
        var measurement = verified.measurement().orElseThrow();
        assertEquals(Coverage.FULL_FILE, measurement.coverage());
        assertEquals(24, measurement.frameCount().orElseThrow());
        BigDecimal presentation = display.vmaf(source, destination, 24);
        assertTrue(presentation.compareTo(TARGET) >= 0, presentation::toPlainString);
        assertTrue(result.vmafScore().orElseThrow().subtract(presentation).abs()
                .compareTo(new BigDecimal("0.02")) <= 0, result::toString);
    }

    private void assertDisplayedPassage(Path source, Path destination, Av1ConversionResult result) throws Exception {
        var comparison = new FfmpegPassagePreview().compare(source, destination, result.passage().orElseThrow(), Position.MIDDLE);
        for (byte[] bytes : List.of(comparison.sourcePng(), comparison.outputPng())) {
            var image = ImageIO.read(new ByteArrayInputStream(bytes));
            assertNotNull(image);
            assertEquals(270, image.getWidth());
            assertEquals(360, image.getHeight());
        }
    }

    private void assertRejectsLandscapeReplacement(Path source, Path destination) throws Exception {
        Path changed = directory.resolve("vidéo couchée.mkv");
        media.ffmpeg("-i", destination.toString(), "-map", "0", "-c", "copy", "-c:v", "libsvtav1", "-preset", "12",
                "-svtav1-params", "lp=2", "-vf", "transpose=cclock", "-fps_mode", "passthrough", changed.toString());
        var rejected = new FfmpegAv1Verifier().verify(source, changed,
                Files.createDirectory(directory.resolve("comparaison sans rotation")), AudioMode.AUTO);
        assertEquals(CheckResult.FAILED, rejected.mediaChecks().get(MediaCheck.DIMENSIONS));
        assertTrue(rejected.measurement().isEmpty());
    }

    @Test
    void rejectsAnotherMatrixEvenWhenTheReportedAngleIsTheSame() throws Exception {
        Path source = display.source("matrice voisine.mov");
        display.replaceMatrixCoefficient(source, 32768);
        assertRefusal(source, Reason.QUICKTIME_DISPLAY_MATRIX);
    }

    @Test
    void rejectsAnotherCleanApertureWithoutResizingTheOriginal() throws Exception {
        Path source = display.source("recadrage voisin.mov");
        display.replaceCleanApertureWidth(source, 1304);
        assertRefusal(source, Reason.QUICKTIME_DISPLAY_CROP);
    }

    @Test
    void stillRefusesOneTickOfCadenceDrift() throws Exception {
        Path source = new QuickTimeVariableTestMedia(directory).source("temps déplacés.mov",
                QuickTimeVariableTestMedia.Variant.QUASI_CONSTANT);
        assertRefusal(source, Reason.UNSUPPORTED_FRAME_TIMING);
    }

    @Test
    void doesNotPublishATruncatedMovieOrReplaceAnOccupiedDestination() throws Exception {
        Path source = display.source("original.mov");
        byte[] sourceDigest = sha256(source);
        Path occupied = Files.writeString(directory.resolve("occupée.mkv"), "Destination to preserve");
        byte[] occupiedDigest = sha256(occupied);
        Path truncated = directory.resolve("tronquée.mov");
        byte[] complete = Files.readAllBytes(source);
        Files.write(truncated, Arrays.copyOf(complete, complete.length - 200));
        byte[] truncatedDigest = sha256(truncated);
        Path destination = directory.resolve("tronquée.mkv");
        var converter = media.converter();

        assertThrows(FileAlreadyExistsException.class,
                () -> converter.convert(source, occupied, 95, AudioMode.AUTO, ignored -> { }));
        assertThrows(IOException.class, () -> converter.convert(truncated, destination, 95, AudioMode.AUTO, ignored -> { }));

        assertFalse(Files.exists(destination));
        assertArrayEquals(sourceDigest, sha256(source));
        assertArrayEquals(occupiedDigest, sha256(occupied));
        assertArrayEquals(truncatedDigest, sha256(truncated));
        assertNoWorkspace();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void detectsANewSourceFingerprintJustBeforeVerifiedPublication(boolean fractionalCadence) throws Exception {
        Path source = fractionalCadence ? new QuickTimeVariableTestMedia(directory)
                .fractionalSource("source remplacée.mov", QuickTimeVariableTestMedia.FractionalVariant.TIE_EVEN)
                : display.source("source remplacée.mov");
        Path output = directory.resolve("future publication.mkv");
        byte[] replacement = Files.readAllBytes(source);
        replacement[15] ^= 1; // Change only the container's minor version without changing the source length.
        FileTime modified = Files.getLastModifiedTime(source);
        Path expected = Files.write(directory.resolve("empreinte attendue"), replacement);
        var failure = assertThrows(ConversionPreflightException.class,
                () -> media.converter().convert(source, output, 95, AudioMode.AUTO, stage -> {
                    if (stage == ConversionStage.PUBLISHING) {
                        try {
                            Files.write(source, replacement);
                            Files.setLastModifiedTime(source, modified);
                        } catch (IOException changeFailure) {
                            throw new UncheckedIOException(changeFailure);
                        }
                    }
                }));

        assertEquals(ConversionPreflightException.Reason.SOURCE_CHANGED, failure.reason());
        assertArrayEquals(sha256(expected), sha256(source));
        assertFalse(Files.exists(output));
        assertNoWorkspace();
    }

    @Test
    void preservesAnOccupantThatAppearedDuringConversion() throws Exception {
        Path source = display.source("conversion suivie.mov");
        byte[] original = sha256(source);
        Path output = directory.resolve("occupée tardivement.mkv");
        Path expected = Files.writeString(directory.resolve("empreinte attendue"), "Created before the final link");

        assertThrows(FileAlreadyExistsException.class,
                () -> media.converter().convert(source, output, 95, AudioMode.AUTO, stage -> {
                    if (stage == ConversionStage.PUBLISHING) {
                        try {
                            Files.write(output, Files.readAllBytes(expected), StandardOpenOption.CREATE_NEW);
                        } catch (IOException changeFailure) {
                            throw new UncheckedIOException(changeFailure);
                        }
                    }
                }));

        assertArrayEquals(original, sha256(source));
        assertArrayEquals(sha256(expected), sha256(output));
        assertNoWorkspace();
    }

    private void assertRefusal(Path source, Reason expectation) throws Exception {
        Path destination = directory.resolve("refusée.mkv");
        byte[] original = sha256(source);
        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> media.converter().convert(source, destination, 95, AudioMode.AUTO, ignored -> { }));
        assertEquals(expectation, refusal.reason(), refusal::toString);
        assertFalse(Files.exists(destination));
        assertArrayEquals(original, sha256(source));
        assertNoWorkspace();
    }

    private void assertNoWorkspace() throws IOException {
        try (var entries = Files.list(directory)) {
            assertTrue(entries.noneMatch(path -> path.getFileName().toString().startsWith(".slimdeo-")));
        }
        Path records = directory.resolve("state/workspaces");
        if (Files.isDirectory(records)) {
            try (var entries = Files.list(records)) {
                assertTrue(entries.noneMatch(path -> path.getFileName().toString().endsWith(".properties")));
            }
        }
    }
}
