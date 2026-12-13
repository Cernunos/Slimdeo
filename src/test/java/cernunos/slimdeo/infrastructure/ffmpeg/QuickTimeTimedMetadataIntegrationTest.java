// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.ffprobe.FfprobeDiscovery;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;

import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.indexOf;
import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.read;
import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.sha256;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class QuickTimeTimedMetadataIntegrationTest {
    private static final int TARGET = 95;
    private static final String ORIGINAL_MOOV = "source-quicktime-moov.movbox";

    @TempDir
    Path directory;
    private TimedMetadataTestMedia media;

    @BeforeEach
    void createTestMedia() {
        media = new TimedMetadataTestMedia(directory);
    }

    @Test
    void discoversAnalyzesAndPublishesTwoBoxedTimedTracksInAutomaticMode() throws Exception {
        Path source = source("deux pistes filmées.mov");
        byte[] sourceDigest = sha256(source);
        var files = new LocalBatchFiles();
        var request = new BatchRequest(List.of(source), List.of(), Optional.empty(), false, "-av1")
                .withContentSearch(true);
        var plan = new PlanAv1Batch(files, new FfprobeDiscovery()).plan(request);
        var entry = plan.entries().getFirst();
        var conversion = media.converter();
        assertTrue(entry.ready(), entry::toString);

        var analysis = new AnalyzeAv1Batch(conversion, files).analyze(plan, TARGET, AudioMode.AUTO, ignored -> { }).getFirst();

        assertTrue(analysis.error().isEmpty(), analysis::toString);
        assertTrue(analysis.analysis().orElseThrow().reachesSampleTarget(), analysis::toString);
        Path destination = entry.destination().orElseThrow();
        assertFalse(Files.exists(destination));

        var result = conversion.convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertTrue(Files.size(destination) < Files.size(source));
        assertEquals(Optional.of("flac"), result.outputAudioCodec());
        assertArrayEquals(sourceDigest, sha256(source));
        try (ZipFile archive = media.readArchive(destination)) {
            media.assertArchive(source, archive, ORIGINAL_MOOV);
        }
        var verified = new FfmpegAv1Verifier().verify(source, destination, Files.createDirectory(directory.resolve("proof")),
                AudioMode.AUTO);
        assertEquals(PublicationDecision.ELIGIBLE, PublicationPolicy.assess(QualityTarget.VMAF_95, verified));
        var measurement = verified.measurement().orElseThrow();
        assertEquals(Coverage.FULL_FILE, measurement.coverage());
        assertEquals(30, measurement.frameCount().orElseThrow());
        assertEquals(media.audioHash(source, "-af", "atrim=end_sample=52920"), media.audioHash(destination));
    }

    @Test
    void refusesAnArchiveWithAlteredOriginalQuickTimeMetadata() throws Exception {
        Path source = source("original.mov");
        byte[] sourceDigest = sha256(source);
        Path published = directory.resolve("verified.mkv");
        assertTrue(media.converter().convert(source, published, TARGET, AudioMode.AUTO, ignored -> { }).published());
        Path changedArchive = directory.resolve("changed.zip");
        try (ZipFile original = media.readArchive(published); var modified = new ZipOutputStream(Files.newOutputStream(changedArchive))) {
            for (ZipEntry attachment : original.stream().toList()) {
                modified.putNextEntry(new ZipEntry(attachment.getName()));
                byte[] bytes = read(original, attachment.getName());
                if (ORIGINAL_MOOV.equals(attachment.getName())) {
                    bytes[bytes.length - 1] ^= 1;
                }
                modified.write(bytes);
                modified.closeEntry();
            }
        }
        Path damaged = directory.resolve("damaged-archive.mkv");
        media.ffmpeg("-i", published.toString(), "-map", "0:v:0", "-map", "0:a:0", "-c", "copy", "-attach", changedArchive.toString(),
                "-metadata:s:t:0", "filename=" + CameraArchiveParts.ZIP_NAME, "-metadata:s:t:0", "mimetype=" + CameraArchiveParts.ZIP_TYPE,
                damaged.toString());

        var verified = new FfmpegAv1Verifier().verify(source, damaged, Files.createDirectory(directory.resolve("proof")),
                AudioMode.AUTO);

        assertEquals(CheckResult.FAILED, verified.mediaChecks().get(MediaCheck.CAMERA_ARCHIVE));
        assertEquals(PublicationDecision.CAMERA_ARCHIVE_CHANGED, PublicationPolicy.assess(QualityTarget.VMAF_95, verified));
        assertTrue(verified.measurement().isEmpty());
        assertArrayEquals(sourceDigest, sha256(source));
    }

    @Test
    void refusesUnknownCompanionTrackAndKeepsItsSource() throws Exception {
        Path source = source("mixed.mov");
        byte[] bytes = Files.readAllBytes(source);
        int sampleDescription = indexOf(bytes, "mebx", 0);
        System.arraycopy("gpmd".getBytes(StandardCharsets.US_ASCII), 0, bytes, sampleDescription, 4);
        Files.write(source, bytes);
        byte[] sourceDigest = sha256(source);
        Path destination = directory.resolve("mixed.mkv");

        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> media.converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { }));

        assertEquals(UnsupportedSourceException.Reason.ADDITIONAL_TRACK, refusal.reason());
        assertEquals("gpmd", refusal.detectedTrack().orElseThrow().tag());
        assertFalse(Files.exists(destination));
        assertArrayEquals(sourceDigest, sha256(source));
    }

    @Test
    void refusesTheNeighboringSingleMetadataTrackProfile() throws Exception {
        Path source = source("one stream.mov");
        byte[] full = Files.readAllBytes(source);
        int movie = indexOf(full, "moov", 0) - 4;
        byte[] oneMetadataTrack = withoutLastMovieTrack(full, movie);
        Files.write(source, oneMetadataTrack);
        byte[] digest = sha256(source);
        Path destination = directory.resolve("one-stream.mkv");

        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> media.converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { }));

        assertEquals(UnsupportedSourceException.Reason.ADDITIONAL_TRACK, refusal.reason());
        assertEquals("mebx", refusal.detectedTrack().orElseThrow().tag());
        assertFalse(Files.exists(destination));
        assertArrayEquals(digest, sha256(source));
    }

    @Test
    void refusesAnEditThatHidesAnOriginalMetadataSample() throws Exception {
        Path source = source("edited.mov");
        byte[] sourceBytes = Files.readAllBytes(source);
        String boxTypes = new String(sourceBytes, StandardCharsets.ISO_8859_1);
        int editList = boxTypes.lastIndexOf("elst", boxTypes.indexOf("mebx"));
        var boxes = ByteBuffer.wrap(sourceBytes);
        assertEquals(480, boxes.getInt(editList + 24));
        assertEquals(0, boxes.getInt(editList + 28));
        // The second edit now presents only the last two of the three 160 ms samples.
        boxes.putInt(editList + 24, 320);
        boxes.putInt(editList + 28, 160);
        Files.write(source, sourceBytes);
        byte[] digest = sha256(source);
        Path destination = directory.resolve("edited.mkv");

        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> media.converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { }));

        assertEquals(UnsupportedSourceException.Reason.ADDITIONAL_TRACK, refusal.reason());
        assertEquals("mebx", refusal.detectedTrack().orElseThrow().tag());
        assertTrue(refusal.getMessage().contains("sample tables"), refusal::toString);
        assertFalse(Files.exists(destination));
        assertArrayEquals(digest, sha256(source));
    }

    @Test
    void refusesTruncatedMovieWithoutPublishing() throws Exception {
        Path truncated = source("truncated.mov");
        byte[] full = Files.readAllBytes(truncated);
        Files.write(truncated, Arrays.copyOf(full, full.length - 200));
        byte[] truncatedDigest = sha256(truncated);
        Path destination = directory.resolve("truncated.mkv");
        assertThrows(IOException.class, () -> media.converter().convert(truncated, destination, TARGET, AudioMode.AUTO, ignored -> { }));
        assertFalse(Files.exists(destination));
        assertArrayEquals(truncatedDigest, sha256(truncated));
    }

    @Test
    void keepsAnOccupiedDestinationAndItsSource() throws Exception {
        Path complete = source("complete.mov");
        byte[] sourceDigest = sha256(complete);
        Path occupied = Files.writeString(directory.resolve("complete.mkv"), "Destination to preserve");
        byte[] occupiedDigest = sha256(occupied);
        assertThrows(FileAlreadyExistsException.class,
                () -> media.converter().convert(complete, occupied, TARGET, AudioMode.AUTO, ignored -> { }));
        assertArrayEquals(occupiedDigest, sha256(occupied));
        assertArrayEquals(sourceDigest, sha256(complete));
    }

    @Test
    void cancelsAtTheStartOfIntegralVerificationWithoutPublishing() throws Exception {
        Path source = source("cancel.mov");
        byte[] digest = sha256(source);
        Path destination = directory.resolve("cancel.mkv");
        try {
            assertThrows(InterruptedException.class,
                    () -> media.converter().convert(source, destination, TARGET, AudioMode.AUTO, stage -> {
                        if (stage == ConversionStage.VERIFYING) {
                            Thread.currentThread().interrupt();
                        }
                    }));
        } finally {
            Thread.interrupted();
        }
        assertFalse(Files.exists(destination));
        assertArrayEquals(digest, sha256(source));
    }

    private Path source(String name) throws IOException {
        return media.source("quicktime-dual-mebx.mov.b64", name);
    }

    private static byte[] withoutLastMovieTrack(byte[] source, int movie) {
        var original = ByteBuffer.wrap(source);
        int track = -1;
        for (int child = movie + 8; child < source.length; child += original.getInt(child)) {
            if (original.getInt(child + 4) == 0x7472616b) { // trak
                track = child;
            }
        }
        assertTrue(track > movie && track + original.getInt(track) == source.length);
        byte[] trimmed = Arrays.copyOf(source, track);
        ByteBuffer.wrap(trimmed).putInt(movie, trimmed.length - movie);
        return trimmed;
    }
}
