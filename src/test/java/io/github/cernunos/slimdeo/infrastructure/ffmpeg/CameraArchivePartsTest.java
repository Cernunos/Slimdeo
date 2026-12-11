// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CameraArchivePartsTest {
    @TempDir
    Path directory;

    @Test
    void keepsSmallArchiveAsOneZipAttachment() throws Exception {
        Path archive = Files.writeString(directory.resolve("camera.zip"), "data");
        var signatures = CameraArchiveParts.signatures(archive, 8);

        assertEquals(List.of(new CameraArchiveParts.Part(archive, CameraArchiveParts.ZIP_NAME, "application/zip")),
                CameraArchiveParts.materialize(archive, 8));
        assertEquals(List.of(new CameraArchiveParts.Signature(CameraArchiveParts.ZIP_NAME,
                "application/zip", sha256(Files.readAllBytes(archive)))), signatures);
    }

    @Test
    void largeArchiveCanBeReassembledAndEveryPartIsVerified() throws Exception {
        byte[] source = "0123456789abcdefg".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Path archive = Files.write(directory.resolve("camera.zip"), source);
        var signatures = CameraArchiveParts.signatures(archive, 8);
        var parts = CameraArchiveParts.materialize(archive, 8);
        assertFalse(Files.exists(archive));
        assertEquals(List.of("slimdeo-camera-data.zip.part-001", "slimdeo-camera-data.zip.part-002",
                        "slimdeo-camera-data.zip.part-003"),
                parts.stream().map(CameraArchiveParts.Part::name).toList());
        var reassembled = new ByteArrayOutputStream();
        for (int index = 0; index < parts.size(); index++) {
            var part = parts.get(index);
            byte[] data = Files.readAllBytes(part.path());
            assertEquals("application/octet-stream", part.mimeType());
            assertTrue(CameraArchiveParts.known(part.name(), part.mimeType()));
            assertEquals(new CameraArchiveParts.Signature(part.name(), part.mimeType(), sha256(data)),
                    signatures.get(index));
            reassembled.write(data);
        }
        assertArrayEquals(source, reassembled.toByteArray());
    }

    private static String sha256(byte[] data) throws Exception {
        return "SHA256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}
