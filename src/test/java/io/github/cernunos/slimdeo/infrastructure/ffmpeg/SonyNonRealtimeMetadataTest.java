// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException.Reason;

class SonyNonRealtimeMetadataTest {
    @TempDir
    Path directory;

    @Test
    void archivesTheWholeBoxAndReadsOnlySonyCaptureLabels() throws Exception {
        byte[] sony = meta("nrtm", box("idat", ascii("ELUT\0SONYBCUB")), xmlBox(cameraXml("""
                <Item name="CaptureGammaEquation" value="s-log3-cine"/>
                <Item name="CaptureColorPrimaries" value="s-gamut3-cine"/>
                """) + "\0"));
        byte[] original = bytes(box("mdat", new byte[4096]), meta("mdir"), sony);
        Path source = Files.write(directory.resolve("camera.mp4"), original);

        var metadata = SonyNonRealtimeMetadata.read(source).orElseThrow();
        assertEquals(Map.of("capture_gamma_equation", "S-Log3", "capture_color_primaries", "S-Gamut3.Cine"),
                metadata.captureTags());
        var archive = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(archive)) {
            metadata.addTo(zip);
        }
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive.toByteArray()))) {
            assertEquals(SonyNonRealtimeMetadata.ARCHIVE_ENTRY, zip.getNextEntry().getName());
            assertArrayEquals(sony, zip.readAllBytes());
        }
        assertArrayEquals(original, Files.readAllBytes(source));
    }

    @Test
    void ignoresUnrelatedMetadataAndNonCaptureLabels() throws Exception {
        var unrelated = Files.write(directory.resolve("other.mp4"), meta("mdir", xmlBox(cameraXml("""
                <Item name="CaptureGammaEquation" value="s-log3"/>
                """))));
        assertTrue(SonyNonRealtimeMetadata.read(unrelated).isEmpty());

        byte[] metadata = meta("nrtm", xmlBox(cameraXml("""
                <Item name="CaptureGammaEquation" value="s-gamut3"/>
                <Item name="CaptureColorPrimaries" value="rec709"/>
                <Item name="LookGammaEquation" value="s-log3"/>
                """)));
        Path source = Files.write(directory.resolve("sdr.mp4"), metadata);
        assertTrue(SonyNonRealtimeMetadata.read(source).orElseThrow().captureTags().isEmpty());
    }

    @Test
    void handlesExtendedSizesAndABoxExtendingToTheEndOfFile() throws Exception {
        byte[] top = meta("nrtm", box("idat", new byte[] {1, 2, 3}));
        byte[] extended = ByteBuffer.allocate(16 + top.length - 8)
                .putInt(1).put(ascii("meta")).putLong(top.length + 8L).put(top, 8, top.length - 8).array();
        assertTrue(SonyNonRealtimeMetadata.read(Files.write(directory.resolve("extended.mp4"), extended)).isPresent());
        ByteBuffer.wrap(top).putInt(0);
        assertTrue(SonyNonRealtimeMetadata.read(Files.write(directory.resolve("unbounded.mp4"), top)).isPresent());
    }

    @Test
    void rejectsTruncatedAndOversizedMetadata() throws Exception {
        byte[] metadata = meta("nrtm");
        ByteBuffer.wrap(metadata).putInt(metadata.length + 1);
        assertCameraMetadataRefusal(Files.write(directory.resolve("truncated.mp4"), metadata));

        var oversized = directory.resolve("oversized.mp4");
        try (var file = new RandomAccessFile(oversized.toFile(), "rw")) {
            int finalSize = 17 * 1024 * 1024;
            file.writeInt(finalSize);
            file.write(metadata, 4, metadata.length - 4);
            file.writeInt(finalSize - metadata.length);
            file.write(ascii("idat"));
            file.setLength(finalSize);
        }
        assertCameraMetadataRefusal(oversized);
    }

    @Test
    void rejectsMultipleSonyBoxesAndConflictingCaptureLabels() throws Exception {
        var duplicate = Files.write(directory.resolve("duplicate.mp4"), bytes(meta("nrtm"), meta("nrtm")));
        assertCameraMetadataRefusal(duplicate);

        var conflict = Files.write(directory.resolve("conflict.mp4"), meta("nrtm", xmlBox(cameraXml("""
                <Item name="CaptureColorPrimaries" value="s-gamut3-cine"/>
                <Item name="CaptureColorPrimaries" value="s-gamut3"/>
                """))));
        assertCameraMetadataRefusal(conflict);
    }

    @Test
    void refusesDocumentTypesInEmbeddedXml() throws Exception {
        String xml = "<!DOCTYPE NonRealTimeMeta>\n" + cameraXml("");
        assertCameraMetadataRefusal(Files.write(directory.resolve("doctype.mp4"), meta("nrtm", xmlBox(xml))));
    }

    private static void assertCameraMetadataRefusal(Path source) {
        assertEquals(Reason.CAMERA_METADATA_TRACK,
                assertThrows(UnsupportedSourceException.class, () -> SonyNonRealtimeMetadata.read(source)).reason());
    }

    private static byte[] meta(String handler, byte[]... children) {
        return box("meta", new byte[4], box("hdlr", new byte[8], ascii(handler), new byte[12]), bytes(children));
    }

    private static byte[] xmlBox(String xml) {
        return box("xml ", new byte[4], ascii(xml));
    }

    private static String cameraXml(String items) {
        return """
                <NonRealTimeMeta xmlns="urn:schemas-professionalDisc:nonRealTimeMeta:ver.2.30">
                  <AcquisitionRecord>
                    <Group name="CameraUnitMetadataSet">%s</Group>
                  </AcquisitionRecord>
                </NonRealTimeMeta>
                """.formatted(items);
    }

    private static byte[] box(String name, byte[]... payload) {
        byte[] children = bytes(payload);
        return ByteBuffer.allocate(8 + children.length).putInt(8 + children.length).put(ascii(name)).put(children).array();
    }

    private static byte[] bytes(byte[]... parts) {
        var output = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            output.writeBytes(part);
        }
        return output.toByteArray();
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
