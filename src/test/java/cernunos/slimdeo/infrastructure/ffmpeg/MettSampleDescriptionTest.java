// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MettSampleDescriptionTest {
    private static final String META = "application/meta";
    private static final String IMAGE = "application/microvideo-image-meta";
    private static final String HIGHRES = "application/motionphoto-highres";
    private static final String STREAM = "application/microvideo-meta-stream";

    @TempDir
    Path directory;

    @Test
    void acceptsIsoLayoutWithLocalDataReferenceAndEmptyContentEncoding() throws IOException {
        assertEquals(new MettSampleDescription(IMAGE, MettSampleDescription.Layout.ISO), read(iso(IMAGE, "", 1)));
        assertThrows(IOException.class, () -> read(iso(IMAGE, "application/zip", 1)));
        assertThrows(IOException.class, () -> read(iso(IMAGE, "", 2)));
        assertThrows(IOException.class, () -> read(iso("application/json", "", 1)));
        byte[] nonzeroReserved = iso(IMAGE, "", 1);
        nonzeroReserved[5] = 1;
        assertThrows(IOException.class, () -> read(nonzeroReserved));
    }

    @Test
    void acceptsOnlyExactAndroidDualMimeLayout() throws IOException {
        assertEquals(new MettSampleDescription(META, MettSampleDescription.Layout.ANDROID_DUAL_MIME), read(android(META, META)));
        assertThrows(IOException.class, () -> read(android(META, IMAGE)));
        assertThrows(IOException.class, () -> read(android(IMAGE, META)));
        assertThrows(IOException.class, () -> read((META + '\0').getBytes(StandardCharsets.US_ASCII)));
        assertThrows(IOException.class, () -> read((META + '\0' + META).getBytes(StandardCharsets.US_ASCII)));
        assertThrows(IOException.class, () -> read((META + '\0' + META + "\0\0").getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void requiresBothDistinctMimeTypesWithTheSameLayoutRegardlessOfOrder() throws IOException {
        var isoMeta = read(iso(META, "", 1));
        var isoImage = read(iso(IMAGE, "", 1));
        var androidMeta = read(android(META, META));
        var androidImage = read(android(IMAGE, IMAGE));

        var profile = TimedMetadataProfile.PIXEL_METT;
        MettSampleDescription.requireQualifiedLayout(List.of(isoImage, isoMeta), profile);
        MettSampleDescription.requireQualifiedLayout(List.of(androidMeta, androidImage), profile);
        assertThrows(IOException.class,
                () -> MettSampleDescription.requireQualifiedLayout(List.of(isoMeta, androidImage), profile));
        assertThrows(IOException.class,
                () -> MettSampleDescription.requireQualifiedLayout(List.of(isoMeta, isoMeta), profile));
    }

    @Test
    void requiresTheDistinctAndroidMotionPhotoDescriptions() throws IOException {
        var highres = read(android(HIGHRES, HIGHRES));
        var stream = read(android(STREAM, STREAM));
        var image = read(android(IMAGE, IMAGE));
        var legacyMeta = read(android(META, META));
        var isoHighres = read(iso(HIGHRES, "", 1));
        var profile = TimedMetadataProfile.PIXEL_MOTION_PHOTO;

        MettSampleDescription.requireQualifiedLayout(List.of(stream, image, highres), profile);
        assertThrows(IOException.class,
                () -> MettSampleDescription.requireQualifiedLayout(List.of(stream, legacyMeta, highres), profile));
        assertThrows(IOException.class,
                () -> MettSampleDescription.requireQualifiedLayout(List.of(stream, image, isoHighres), profile));
        assertThrows(IOException.class,
                () -> MettSampleDescription.requireQualifiedLayout(List.of(stream, stream, image), profile));
        assertThrows(IOException.class, () -> MettSampleDescription.requireQualifiedLayout(List.of(stream, image, highres),
                TimedMetadataProfile.PIXEL_METT));
        assertTrue(image.isPunctual());
        assertFalse(highres.isPunctual());
        assertFalse(stream.isPunctual());
    }

    private MettSampleDescription read(byte[] payload) throws IOException {
        var box = ByteBuffer.allocate(8 + payload.length).putInt(8 + payload.length)
                .putInt(IsoMediaBoxes.type("mett")).put(payload);
        Path sample = Files.write(directory.resolve("description.mp4box"), box.array());
        try (var file = new RandomAccessFile(sample.toFile(), "r")) {
            return MettSampleDescription.read(file, IsoMediaBoxes.header(file, 0, file.length()));
        }
    }

    private static byte[] iso(String mime, String encoding, int dataReference) {
        byte[] fields = (encoding + '\0' + mime + '\0').getBytes(StandardCharsets.US_ASCII);
        return ByteBuffer.allocate(8 + fields.length).put(new byte[6]).putShort((short) dataReference).put(fields).array();
    }

    private static byte[] android(String first, String second) {
        return (first + '\0' + second + '\0').getBytes(StandardCharsets.US_ASCII);
    }
}
