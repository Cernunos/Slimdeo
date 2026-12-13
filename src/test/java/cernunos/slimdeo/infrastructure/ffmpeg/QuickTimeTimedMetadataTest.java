// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;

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
