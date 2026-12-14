// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuickTimeTimedMetadataTest {
    @TempDir
    Path directory;

    @Test
    void relatesTwoTrackIdsToDeclaredSamplesAndRejectsPositionsOutsideMediaData() throws Exception {
        byte[] source = fixture();
        var metadata = QuickTimeTimedMetadata.read(write(source));
        int media = tags(source).indexOf("mdat");
        int lastMediaByte = media + ByteBuffer.wrap(source).getInt(media - 4) - 5;

        assertEquals(Map.of(3L, 3L, 4L, 3L), metadata.sampleCounts());
        assertTrue(metadata.containsMediaBytes(media + 4, 1));
        assertTrue(metadata.containsMediaBytes(lastMediaByte, 1));
        assertFalse(metadata.containsMediaBytes(lastMediaByte, 2));
        assertFalse(metadata.containsMediaBytes(media + 3, 1));
        assertFalse(metadata.containsMediaBytes(media + 4, Long.MAX_VALUE));
    }

    @Test
    void rejectsAnOversizedSampleBeforeReadingPackets() throws IOException {
        byte[] source = fixture();
        var tags = tags(source);
        int sampleSizes = tags.indexOf("stsz", tags.indexOf("mebx"));
        ByteBuffer.wrap(source).putInt(sampleSizes + 16, 1024 * 1024 + 1);

        assertProfileRefusal(source, "exceeds the size limit");
    }

    @Test
    void rejectsAKeyWithoutDeclarationAndAnExternalDataReference() throws IOException {
        byte[] missingDeclaration = fixture();
        var tags = tags(missingDeclaration);
        int keyDeclaration = tags.indexOf("keyd", tags.indexOf("mebx"));
        ByteBuffer.wrap(missingDeclaration).putInt(keyDeclaration, IsoMediaBoxes.type("free"));
        assertProfileRefusal(missingDeclaration, "missing or duplicated");

        byte[] external = fixture();
        int dataReference = tags.lastIndexOf("alis", tags.indexOf("mebx"));
        ByteBuffer.wrap(external).putInt(dataReference + 4, 0);
        assertProfileRefusal(external, "external or unsupported media data");
    }

    @Test
    void rejectsFragmentsAndHonorsCancellation() throws IOException {
        byte[] source = fixture();
        byte[] fragmented = ByteBuffer.allocate(source.length + 8).put(source)
                .putInt(8).putInt(IsoMediaBoxes.type("moof")).array();
        assertProfileRefusal(fragmented, "non-fragmented QuickTime");

        Path movie = write(source);
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> QuickTimeTimedMetadata.read(movie));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void rejectsARepeatedEditOrAChangeOfMetadataPlaybackRate() throws IOException {
        byte[] repeated = fixture();
        var tags = tags(repeated);
        int edits = tags.lastIndexOf("elst", tags.indexOf("mebx"));
        ByteBuffer.wrap(repeated).putInt(edits + 8, 3);
        assertProfileRefusal(repeated, "at most one leading empty edit");

        byte[] slowed = fixture();
        ByteBuffer.wrap(slowed).putInt(edits + 20, 0x00008000);
        assertProfileRefusal(slowed, "unsupported start, duration or rate");
    }

    @Test
    void relatesBothMp4DescriptionLayoutsToTheirOriginalTrackIds() throws Exception {
        assertMettLayout("pixel-dual-mett-iso.mp4.b64", MettSampleDescription.Layout.ISO);
        assertMettLayout("pixel-dual-mett-android.mp4.b64", MettSampleDescription.Layout.ANDROID_DUAL_MIME);
    }

    @Test
    void rejectsAnMp4TimedMetadataTrackWithoutAValidTimescale() throws Exception {
        Path movie = new TimedMetadataTestMedia(directory).source("pixel-dual-mett-iso.mp4.b64", "invalid-clock.mp4");
        byte[] source = Files.readAllBytes(movie);
        var tags = tags(source);
        int mediaHeader = tags.lastIndexOf("mdhd", tags.indexOf("mett"));
        ByteBuffer.wrap(source).putInt(mediaHeader + 16, 0);
        Files.write(movie, source);

        var failure = assertThrows(UnsupportedSourceException.class,
                () -> QuickTimeTimedMetadata.read(movie, TimedMetadataProfile.PIXEL_METT));
        assertEquals("mett", failure.detectedTrack().orElseThrow().tag());
        assertTrue(failure.getMessage().contains("media timescale"), failure::getMessage);
    }

    @Test
    void archivesTheOriginalBytesOfAnInstantaneousImageSample() throws Exception {
        var fixture = punctualImageSample();
        var metadata = QuickTimeTimedMetadata.read(fixture.movie(), TimedMetadataProfile.PIXEL_METT);
        var sample = metadata.terminalSamples().get(4L);
        int length = fixture.bytes().getInt(fixture.sizes() + 16);
        int offset = fixture.bytes().getInt(fixture.offsets() + 12);
        assertEquals(1L, metadata.sampleCounts().get(4L));
        assertEquals(0, sample.tick());
        assertEquals(length, sample.size());
        assertEquals(offset, sample.offset());

        var archive = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(archive)) {
            metadata.addTo(zip);
        }
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive.toByteArray()))) {
            assertEquals(QuickTimeTimedMetadata.MP4_ARCHIVE_ENTRY, zip.getNextEntry().getName());
            assertEquals("data-tracks-raw/track-4-offset-" + offset + ".bin", zip.getNextEntry().getName());
            assertArrayEquals(Arrays.copyOfRange(fixture.bytes().array(), offset, offset + length), zip.readAllBytes());
        }
    }

    @Test
    void refusesAnInstantaneousSamplePointingOutsideMediaData() throws Exception {
        var fixture = punctualImageSample();
        fixture.bytes().putInt(fixture.offsets() + 12, 0);
        Files.write(fixture.movie(), fixture.bytes().array());

        var failure = assertThrows(UnsupportedSourceException.class,
                () -> QuickTimeTimedMetadata.read(fixture.movie(), TimedMetadataProfile.PIXEL_METT));
        assertTrue(failure.getMessage().contains("outside its local media data"), failure::getMessage);
    }

    @Test
    void acceptsAnUnknownMediaHeaderDurationForOrdinaryPositiveSamples() throws Exception {
        Path movie = new TimedMetadataTestMedia(directory).source("pixel-dual-mett-android.mp4.b64", "unknown-duration.mp4");
        byte[] source = Files.readAllBytes(movie);
        var tags = tags(source);
        int description = tags.lastIndexOf("mett");
        int media = tags.lastIndexOf("mdia", description) - Integer.BYTES;
        int track = tags.lastIndexOf("trak", media) - Integer.BYTES;
        int movieBox = tags.lastIndexOf("moov", track) - Integer.BYTES;
        int header = tags.lastIndexOf("mdhd", description) - Integer.BYTES;
        var original = ByteBuffer.wrap(source);
        var updated = ByteBuffer.allocate(source.length + 12);
        // The metadata tables follow mdat in this fixture, so the existing chunk offsets remain valid.
        updated.put(source, 0, header).putInt(original.getInt(header) + 12).putInt(IsoMediaBoxes.type("mdhd"))
                .putInt(0x01000000).putLong(Integer.toUnsignedLong(original.getInt(header + 12)))
                .putLong(Integer.toUnsignedLong(original.getInt(header + 16))).putInt(original.getInt(header + 20))
                .putLong(-1L).put(source, header + 28, source.length - header - 28);
        for (int box : new int[]{media, track, movieBox}) {
            updated.putInt(box, original.getInt(box) + 12);
        }
        Files.write(movie, updated.array());

        var metadata = QuickTimeTimedMetadata.read(movie, TimedMetadataProfile.PIXEL_METT);
        assertEquals(Map.of(3L, 3L, 4L, 3L), metadata.sampleCounts());
        assertTrue(metadata.terminalSamples().isEmpty());
    }

    private InstantaneousFixture punctualImageSample() throws IOException {
        Path movie = new TimedMetadataTestMedia(directory).source("pixel-dual-mett-android.mp4.b64", "punctual.mp4");
        byte[] source = Files.readAllBytes(movie);
        var bytes = ByteBuffer.wrap(source);
        var tags = tags(source);
        int description = tags.lastIndexOf("mett");
        int edits = tags.lastIndexOf("edts", description);
        bytes.putInt(edits, IsoMediaBoxes.type("free"));
        int header = tags.lastIndexOf("mdhd", description);
        bytes.putInt(header + 20, 0);
        int times = tags.indexOf("stts", description);
        shortenTable(bytes, times, 24);
        bytes.putInt(times + 8, 1).putInt(times + 12, 1).putInt(times + 16, 0);
        int sizes = tags.indexOf("stsz", description);
        shortenTable(bytes, sizes, 24);
        bytes.putInt(sizes + 12, 1);
        int mapping = tags.indexOf("stsc", description);
        bytes.putInt(mapping + 16, 1);
        int offsets = tags.indexOf("stco", description);
        Files.write(movie, source);
        return new InstantaneousFixture(movie, bytes, sizes, offsets);
    }

    private static void shortenTable(ByteBuffer buffer, int tag, int newLength) {
        int start = tag - Integer.BYTES;
        int oldLength = buffer.getInt(start);
        buffer.putInt(start, newLength).putInt(start + newLength, oldLength - newLength)
                .putInt(start + newLength + Integer.BYTES, IsoMediaBoxes.type("free"));
    }

    private record InstantaneousFixture(Path movie, ByteBuffer bytes, int sizes, int offsets) { }

    private void assertMettLayout(String resource, MettSampleDescription.Layout layout) throws Exception {
        Path movie = new TimedMetadataTestMedia(directory).source(resource, "metadata.mp4");
        assertThrows(UnsupportedSourceException.class, () -> QuickTimeTimedMetadata.read(movie));
        var metadata = QuickTimeTimedMetadata.read(movie, TimedMetadataProfile.PIXEL_METT);
        var descriptions = metadata.mettDescriptions();

        assertEquals(TimedMetadataProfile.PIXEL_METT, metadata.profile());
        assertEquals(metadata.sampleCounts().keySet(), descriptions.keySet());
        assertEquals(Set.of(new MettSampleDescription("application/meta", layout),
                new MettSampleDescription("application/microvideo-image-meta", layout)), Set.copyOf(descriptions.values()));
    }

    private void assertProfileRefusal(byte[] bytes, String detail) throws IOException {
        Path movie = write(bytes);
        var failure = assertThrows(UnsupportedSourceException.class, () -> QuickTimeTimedMetadata.read(movie));
        assertEquals(UnsupportedSourceException.Reason.ADDITIONAL_TRACK, failure.reason());
        assertEquals("mebx", failure.detectedTrack().orElseThrow().tag());
        assertTrue(failure.getMessage().contains(detail), failure::getMessage);
    }

    private Path write(byte[] source) throws IOException {
        return Files.write(directory.resolve("source.mov"), source);
    }

    private static byte[] fixture() throws IOException {
        try (var source = QuickTimeTimedMetadataTest.class.getResourceAsStream("/media/quicktime-dual-mebx.mov.b64")) {
            return Base64.getMimeDecoder().decode(source.readAllBytes());
        }
    }

    private static String tags(byte[] source) {
        return new String(source, StandardCharsets.ISO_8859_1);
    }
}
