// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ProbeRowsTest {
    @TempDir
    Path directory;

    @Test
    void readsCameraPacketAttributesAboveTheDefaultXmlLimits() throws Exception {
        Path report = directory.resolve("camera-packets.xml");
        // A 19,456-byte RTMD sample occupies many more characters in FFprobe's escaped hex/ASCII dump.
        int escapedCharacters = 6 * 19456;
        Files.writeString(report, "<ffprobe><packets><packet size=\"19456\" data=\""
                + "&amp;".repeat(escapedCharacters) + "\"/></packets></ffprobe>");
        try (var rows = ProbeRows.cameraPacketReport(report)) {
            var packet = rows.next();
            assertEquals(19456, packet.number("size"));
            assertEquals(escapedCharacters, packet.field("data").length());
            assertNull(rows.next());
        }
    }
}
