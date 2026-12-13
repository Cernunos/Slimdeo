// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.ConvertAv1;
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
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class QuickTimeTimedMetadataIntegrationTest {
    private static final Duration TIMEOUT = Duration.ofMinutes(2);
    private static final int TARGET = 95;
    private static final String ORIGINAL_MOOV = "source-quicktime-moov.movbox";

    @TempDir
    Path directory;

    @Test
    void discoversAnalyzesAndPublishesTwoBoxedTimedTracksInAutomaticMode() throws Exception {
        Path source = source("deux pistes filmées.mov");
        byte[] sourceDigest = sha256(source);
        var files = new LocalBatchFiles();
        var request = new BatchRequest(List.of(source), List.of(), Optional.empty(), false, "-av1")
                .withContentSearch(true);
        var plan = new PlanAv1Batch(files, new FfprobeDiscovery()).plan(request);
        var entry = plan.entries().getFirst();
        var conversion = converter();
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
        assertArchive(source, destination);
        var verified = new FfmpegAv1Verifier().verify(source, destination, Files.createDirectory(directory.resolve("proof")),
                AudioMode.AUTO);
        assertEquals(PublicationDecision.ELIGIBLE, PublicationPolicy.assess(QualityTarget.VMAF_95, verified));
        var measurement = verified.measurement().orElseThrow();
        assertEquals(Coverage.FULL_FILE, measurement.coverage());
        assertEquals(30, measurement.frameCount().orElseThrow());
        assertEquals(audioHash(source, "-af", "atrim=end_sample=52920"), audioHash(destination));
    }

    @Test
    void refusesAnArchiveWithAlteredOriginalQuickTimeMetadata() throws Exception {
        Path source = source("original.mov");
        byte[] sourceDigest = sha256(source);
        Path published = directory.resolve("verified.mkv");
        assertTrue(converter().convert(source, published, TARGET, AudioMode.AUTO, ignored -> { }).published());
        Path changedArchive = directory.resolve("changed.zip");
        try (ZipFile original = readArchive(published); var modified = new ZipOutputStream(Files.newOutputStream(changedArchive))) {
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
        ffmpeg("-i", published.toString(), "-map", "0:v:0", "-map", "0:a:0", "-c", "copy", "-attach", changedArchive.toString(),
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
                () -> converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { }));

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
                () -> converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { }));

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
                () -> converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { }));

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
        assertThrows(IOException.class, () -> converter().convert(truncated, destination, TARGET, AudioMode.AUTO, ignored -> { }));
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
                () -> converter().convert(complete, occupied, TARGET, AudioMode.AUTO, ignored -> { }));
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
                    () -> converter().convert(source, destination, TARGET, AudioMode.AUTO, stage -> {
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
        try (var fixture = getClass().getResourceAsStream("/media/quicktime-dual-mebx.mov.b64")) {
            assertNotNull(fixture);
            return Files.write(directory.resolve(name), Base64.getMimeDecoder().decode(fixture.readAllBytes()));
        }
    }

    private ConvertAv1 converter() {
        return new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(),
                new LocalConversionWorkspace(Optional.of(directory.resolve("state"))), new FfmpegToolsProbe());
    }

    private void assertArchive(Path source, Path candidate) throws Exception {
        try (ZipFile archive = readArchive(candidate)) {
            byte[] original = Files.readAllBytes(source);
            int header = indexOf(original, "moov", 0) - 4;
            int size = ByteBuffer.wrap(original).getInt(header);
            assertArrayEquals(Arrays.copyOfRange(original, header, header + size), read(archive, ORIGINAL_MOOV));
            assertArrayEquals(packetReport(source, false), read(archive, "data-tracks.xml"));
            assertArrayEquals(packetReport(source, true), read(archive, "data-tracks-unedited.xml"));
        }
    }

    private ZipFile readArchive(Path candidate) throws IOException, InterruptedException {
        Path zip = directory.resolve(candidate.getFileName() + ".zip");
        ffmpeg("-dump_attachment:t:0", zip.toString(), "-i", candidate.toString(), "-map", "0:v:0", "-c:v", "copy", "-frames:v", "0",
                "-f", "null", "-");
        return new ZipFile(zip.toFile());
    }

    private static byte[] read(ZipFile zip, String name) throws IOException {
        var entry = zip.getEntry(name);
        assertNotNull(entry, name);
        try (var input = zip.getInputStream(entry)) {
            return input.readAllBytes();
        }
    }

    private byte[] packetReport(Path source, boolean unedited) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("ffprobe", "-v", "error", "-show_optional_fields", "always",
                "-select_streams", "d", "-show_streams", "-show_packets", "-show_data_hash", "SHA256", "-of", "xml"));
        command.addAll(unedited ? List.of("-ignore_editlist", "1") : List.of("-show_data"));
        command.addAll(List.of("-i", source.toString()));
        return MediaCommands.run(directory, command, TIMEOUT).getBytes(StandardCharsets.UTF_8);
    }

    private String audioHash(Path media, String... options) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("-i", media.toString(), "-map", "0:a:0"));
        command.addAll(List.of(options));
        command.addAll(List.of("-c:a", "pcm_s24le", "-f", "hash", "-hash", "sha256", "-"));
        return ffmpeg(command.toArray(String[]::new));
    }

    private String ffmpeg(String... arguments) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("ffmpeg", "-hide_banner", "-nostdin", "-v", "error", "-n"));
        command.addAll(List.of(arguments));
        return MediaCommands.run(directory, command, TIMEOUT);
    }

    private static byte[] sha256(Path path) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
    }

    private static int indexOf(byte[] contents, String token, int start) {
        byte[] pattern = token.getBytes(StandardCharsets.US_ASCII);
        for (int offset = start; offset <= contents.length - pattern.length; offset++) {
            if (Arrays.equals(contents, offset, offset + pattern.length, pattern, 0, pattern.length)) {
                return offset;
            }
        }
        throw new AssertionError("Fixture atom missing: " + token);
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
