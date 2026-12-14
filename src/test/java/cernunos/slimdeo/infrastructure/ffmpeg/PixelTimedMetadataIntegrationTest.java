// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationDecision;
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
class PixelTimedMetadataIntegrationTest {
    private static final int TARGET = 95;
    private static final String ORIGINAL_MOOV = "source-mp4-moov.mp4box";

    @TempDir
    Path directory;
    private TimedMetadataTestMedia media;

    @BeforeEach
    void createTestMedia() {
        media = new TimedMetadataTestMedia(directory);
    }

    @ParameterizedTest(name = "{0} timed metadata declaration")
    @ValueSource(strings = {"android", "iso"})
    void previewsAnalyzesAndPublishesBothSupportedDeclarations(String layout) throws Exception {
        Path source = source(layout, "pixel.mp4");
        byte[] sourceDigest = sha256(source);
        var files = new LocalBatchFiles();
        var request = new BatchRequest(List.of(source), List.of(), Optional.empty(), false, "-av1")
                .withContentSearch(true);
        var plan = new PlanAv1Batch(files, new FfprobeDiscovery()).plan(request);
        var entry = plan.entries().getFirst();
        var converter = media.converter();
        assertTrue(entry.ready(), entry::toString);

        var estimate = new AnalyzeAv1Batch(converter, files).analyze(plan, TARGET, AudioMode.AUTO, ignored -> { }).getFirst();

        assertTrue(estimate.error().isEmpty(), estimate::toString);
        assertTrue(estimate.analysis().orElseThrow().reachesSampleTarget(), estimate::toString);
        Path destination = entry.destination().orElseThrow();
        assertFalse(Files.exists(destination));

        var result = converter.convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertTrue(Files.size(destination) < Files.size(source));
        assertEquals(Optional.of("flac"), result.outputAudioCodec());
        assertArrayEquals(sourceDigest, sha256(source));
        assertEquals(media.audioHash(source, "-af", "atrim=end_sample=57600"), media.audioHash(destination));
        try (var archive = media.readArchive(destination)) {
            media.assertArchive(source, archive, ORIGINAL_MOOV);
            assertTrackReferenceAndOffsets(archive);
        }
        var evidence = new FfmpegAv1Verifier().verify(source, destination, Files.createDirectory(directory.resolve("proof")),
                AudioMode.AUTO);
        assertEquals(PublicationDecision.ELIGIBLE, PublicationPolicy.assess(QualityTarget.VMAF_95, evidence));
        assertEquals(Coverage.FULL_FILE, evidence.measurement().orElseThrow().coverage());
        assertEquals(30, evidence.measurement().orElseThrow().frameCount().orElseThrow());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("pixelPortraits")
    void publishesPixelWithItsCompleteRotatedPictureAudioAndTimedData(String fixture, List<String> terminalPayloads)
            throws Exception {
        Path source = media.source(fixture + ".mp4.gz.b64", "portrait.mp4");
        Path destination = directory.resolve("portrait-av1.mkv");
        byte[] sourceDigest = sha256(source);
        var converter = media.converter();
        var estimate = converter.analyze(source, Files.size(source), TARGET, AudioMode.AUTO, converter.validateTools());
        assertTrue(estimate.reachesSampleTarget(), estimate::toString);

        var result = converter.convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertEquals(Optional.of("aac"), result.outputAudioCodec());
        assertTrue(result.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(TARGET)) >= 0);
        assertTrue(Files.size(destination) < Files.size(source));
        assertEquals(media.audioHash(source), media.audioHash(destination));
        var original = FfmpegTrackLayout.read(source, directory, false).video();
        var converted = FfmpegTrackLayout.read(destination, directory, true).video();
        assertEquals(original.field("width"), converted.field("height"));
        assertEquals(original.field("height"), converted.field("width"));
        assertEquals("pc", converted.field("color_range"));
        assertTrue(converted.sideData().isEmpty());
        var presentation = new QuickTimeDisplayTestMedia(directory);
        presentation.assertTimestamps(source, original, destination, converted, 30);
        var independent = presentation.vmaf(source, destination, 30);
        assertTrue(independent.compareTo(BigDecimal.valueOf(TARGET)) >= 0, independent::toString);
        try (var archive = media.readArchive(destination)) {
            media.assertArchive(source, archive, ORIGINAL_MOOV);
            assertTerminalMetadataPresent(source, archive, terminalPayloads);
        }
        assertArrayEquals(sourceDigest, sha256(source));
    }

    private static Stream<Arguments> pixelPortraits() {
        return Stream.of(Arguments.of("pixel-portrait", List.of("{\"marker\":\"R4-0\"}")),
                Arguments.of("pixel-motion-photo", List.of("fixture:last-highres", "fixture:stream-29", "fixture:image")));
    }

    private static void assertTerminalMetadataPresent(Path source, ZipFile archive, List<String> expected)
            throws IOException {
        byte[] original = Files.readAllBytes(source);
        var entries = archive.stream().filter(entry -> entry.getName().startsWith("data-tracks-raw/")).toList();
        assertEquals(expected.size(), entries.size());
        for (String token : expected) {
            int offset = indexOf(original, token, 0);
            var entry = entries.stream().filter(item -> item.getName().endsWith("-offset-" + offset + ".bin"))
                    .findFirst().orElseThrow();
            assertArrayEquals(token.getBytes(StandardCharsets.US_ASCII), read(archive, entry.getName()));
        }
    }

    @Test
    void refusesAnUnknownMimeAndANonMatchingAndroidDeclaration() throws Exception {
        Path unknown = source("android", "unknown.mp4");
        byte[] bytes = Files.readAllBytes(unknown);
        int first = indexOf(bytes, "application/meta", 0);
        int second = indexOf(bytes, "application/meta", first + "application/meta".length());
        replaceBoxText(bytes, first, "application/beta");
        replaceBoxText(bytes, second, "application/beta");
        Files.write(unknown, bytes);
        assertRefused(unknown, "mett");

        Path mismatched = source("android", "mismatched.mp4");
        byte[] asymmetric = Files.readAllBytes(mismatched);
        replaceBoxText(asymmetric, indexOf(asymmetric, "application/meta", 0), "application/beta");
        Files.write(mismatched, asymmetric);
        assertRefused(mismatched, "mett");
    }

    @Test
    void refusesADeclaredIsoContentEncoding() throws Exception {
        Path source = source("iso", "encoded.mp4");
        byte[] bytes = Files.readAllBytes(source);
        int mime = indexOf(bytes, "application/meta", 0);
        assertEquals(0, bytes[mime - 1]);
        bytes[mime - 1] = 'g';
        bytes[mime] = 0;
        Files.write(source, bytes);

        assertRefused(source, "mett");
    }

    @Test
    void refusesTheNeighboringSingleMixedAndTripleTrackProfiles() throws Exception {
        Path single = source("android", "single.mp4");
        byte[] original = Files.readAllBytes(single);
        Files.write(single, changeTrackCount(original, false));
        assertRefused(single, "mett");

        Path mixed = source("android", "mixed.mp4");
        byte[] differentTag = Files.readAllBytes(mixed);
        replaceBoxText(differentTag, indexOf(differentTag, "mett", 0), "gpmd");
        Files.write(mixed, differentTag);
        assertRefused(mixed, "gpmd");

        Path triple = source("android", "triple.mp4");
        Files.write(triple, changeTrackCount(original, true));
        assertRefused(triple, "mett");
    }

    @Test
    void refusesAnEditThatHidesAnOriginalMetadataSample() throws Exception {
        Path source = source("android", "edited.mp4");
        byte[] bytes = Files.readAllBytes(source);
        String boxTypes = new String(bytes, StandardCharsets.ISO_8859_1);
        int description = boxTypes.indexOf("mett");
        int edit = boxTypes.lastIndexOf("elst", description);
        int clock = boxTypes.indexOf("stts", description);
        var fields = ByteBuffer.wrap(bytes);
        int firstDuration = fields.getInt(clock + 16);
        assertTrue(firstDuration > 0);
        assertEquals(0, fields.getInt(edit + 28));
        fields.putInt(edit + 24, fields.getInt(edit + 24) - firstDuration);
        fields.putInt(edit + 28, firstDuration);
        Files.write(source, bytes);

        var refusal = assertRefused(source, "mett");

        assertTrue(refusal.getMessage().contains("sample tables"), refusal::toString);
    }

    @Test
    void refusesATruncatedMovieAndProtectsAnOccupiedDestination() throws Exception {
        Path truncated = source("iso", "truncated.mp4");
        byte[] full = Files.readAllBytes(truncated);
        Files.write(truncated, Arrays.copyOf(full, full.length - 200));
        byte[] truncatedDigest = sha256(truncated);
        Path missing = directory.resolve("truncated.mkv");
        assertThrows(IOException.class, () -> media.converter().convert(truncated, missing, TARGET, AudioMode.AUTO, ignored -> { }));
        assertFalse(Files.exists(missing));
        assertArrayEquals(truncatedDigest, sha256(truncated));

        Path original = source("android", "original.mp4");
        byte[] originalDigest = sha256(original);
        Path occupied = Files.writeString(directory.resolve("occupied.mkv"), "Destination to preserve");
        byte[] occupiedDigest = sha256(occupied);
        assertThrows(FileAlreadyExistsException.class,
                () -> media.converter().convert(original, occupied, TARGET, AudioMode.AUTO, ignored -> { }));
        assertArrayEquals(occupiedDigest, sha256(occupied));
        assertArrayEquals(originalDigest, sha256(original));
    }

    @Test
    void cancellationAtVerificationLeavesTheOriginalAndNoDestination() throws Exception {
        Path source = source("android", "cancel.mp4");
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

    @Test
    void refusesANoGainCandidateWithIntactMediaAndArchive() throws Exception {
        Path source = source("android", "candidate-source.mp4");
        byte[] digest = sha256(source);
        Path candidate = directory.resolve("candidate.mkv");
        assertTrue(media.converter().convert(source, candidate, TARGET, AudioMode.AUTO, ignored -> { }).published());
        int padding = Math.toIntExact(Files.size(source) - Files.size(candidate)) - 4;
        assertTrue(padding > 0 && padding < 0x1fffff);
        // A three-byte EBML size keeps the valid trailing Matroska Void out of the media tracks.
        byte[] voidElement = {(byte) 0xec, (byte) (0x20 | (padding >> 16)), (byte) (padding >> 8), (byte) padding};
        try (var output = Files.newOutputStream(candidate, StandardOpenOption.APPEND)) {
            output.write(voidElement);
            output.write(new byte[padding]);
        }
        assertEquals(Files.size(source), Files.size(candidate));

        var evidence = new FfmpegAv1Verifier().verify(source, candidate, Files.createDirectory(directory.resolve("proof")),
                AudioMode.AUTO);

        assertEquals(PublicationDecision.NO_SIZE_GAIN, PublicationPolicy.assess(QualityTarget.VMAF_95, evidence));
        assertArrayEquals(digest, sha256(source));
    }

    private UnsupportedSourceException assertRefused(Path source, String tag) throws Exception {
        byte[] digest = sha256(source);
        Path destination = source.resolveSibling(source.getFileName() + ".mkv");
        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> media.converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { }));
        assertEquals(UnsupportedSourceException.Reason.ADDITIONAL_TRACK, refusal.reason());
        assertEquals(tag, refusal.detectedTrack().orElseThrow().tag());
        assertFalse(Files.exists(destination));
        assertArrayEquals(digest, sha256(source));
        return refusal;
    }

    private static void assertTrackReferenceAndOffsets(ZipFile archive) throws IOException, InterruptedException {
        var filmBox = new String(read(archive, ORIGINAL_MOOV), StandardCharsets.ISO_8859_1);
        assertTrue(filmBox.contains("application/meta\0"));
        assertTrue(filmBox.contains("application/microvideo-image-meta\0"));
        assertTrue(filmBox.contains("cdsc"));
        String presented = new String(read(archive, "data-tracks.xml"), StandardCharsets.UTF_8);
        assertTrue(presented.contains(" pts=\"94\""), presented);
        assertTrue(presented.contains(" pts=\"263\""), presented);
        String sourceTracks = new String(read(archive, "source-metadata.xml"), StandardCharsets.UTF_8);
        try (var rows = new ProbeRows(sourceTracks, "stream")) {
            for (var row = rows.next(); row != null; row = rows.next()) {
                if ("video".equals(row.field("codec_type"))) {
                    assertEquals("0", row.field("start_pts"), sourceTracks);
                    assertEquals("1/12800", row.field("time_base"), sourceTracks);
                    return;
                }
            }
        }
        throw new AssertionError("Video timing missing from metadata archive");
    }

    private Path source(String layout, String name) throws IOException {
        return media.source("pixel-dual-mett-" + layout + ".mp4.b64", name);
    }

    private static void replaceBoxText(byte[] content, int offset, String replacement) {
        byte[] text = replacement.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(text, 0, content, offset, text.length);
    }

    private static byte[] changeTrackCount(byte[] original, boolean duplicate) {
        var data = ByteBuffer.wrap(original);
        int movie = indexOf(original, "moov", 0) - 4;
        int metadata = indexOf(original, "mett", 0);
        int track = movie + 8;
        while (track + data.getInt(track) < metadata) {
            track += data.getInt(track);
        }
        int length = data.getInt(track);
        assertEquals(0x7472616b, data.getInt(track + 4)); // trak
        int suffix = track + length;
        var edited = ByteBuffer.allocate(original.length + (duplicate ? length : -length));
        edited.put(original, 0, track);
        if (duplicate) {
            edited.put(original, track, length);
            edited.put(original, track, length);
            int header = indexOf(original, "tkhd", track);
            edited.putInt(header + length + 16, 50); // A new identifier in the copied version-0 track header.
        }
        edited.put(original, suffix, original.length - suffix);
        edited.putInt(movie, edited.capacity() - movie);
        return edited.array();
    }
}
