// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.inspection.MediaDiagnostic;
import cernunos.slimdeo.application.inspection.MediaDiagnostic.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchMediaDiagnosticsTest {
    private static final String PREFIX = "row.media.";

    @Test
    void roundTripsTheOrderedTrackInventoryAndDisplayMetadata() {
        var metadata = new MediaDiagnostic(Map.of(Field.CODEC, "h264", Field.DISPLAY_ROTATION, "90"), List.of(
                Map.of(Field.STREAM_INDEX, "0", Field.TRACK_TYPE, "video", Field.CODEC_TAG, "avc1"),
                Map.of(Field.STREAM_INDEX, "1", Field.TRACK_TYPE, "audio", Field.CODEC_TAG, "mp4a", Field.CHANNELS, "2")));
        var data = new Properties();
        assertTrue(BatchMediaDiagnostics.read(data, PREFIX).isEmpty());

        BatchMediaDiagnostics.write(data, PREFIX, metadata);

        assertEquals(Optional.of(metadata), BatchMediaDiagnostics.read(data, PREFIX));
    }

    @Test
    void roundTripsTheColorTransferConflictAndDropsUntrustedReplacementValues() {
        var metadata = new MediaDiagnostic(Map.of(Field.CONTAINER_COLOR_TRANSFER, "bt709",
                Field.BITSTREAM_COLOR_TRANSFER, "iec61966-2-1"), List.of());
        var data = new Properties();
        BatchMediaDiagnostics.write(data, PREFIX, metadata);

        assertEquals(Optional.of(metadata), BatchMediaDiagnostics.read(data, PREFIX));

        data.setProperty(PREFIX + "video.bitstream_color_transfer", "/home/private/original.mp4");
        assertEquals(Map.of(Field.CONTAINER_COLOR_TRANSFER, "bt709"),
                BatchMediaDiagnostics.read(data, PREFIX).orElseThrow().video());
    }

    @Test
    void ignoresUnusableSupplementalDataWithoutMakingTheRowUnreadable() {
        var data = new Properties();
        data.setProperty(PREFIX + "tracks", "99");

        assertTrue(BatchMediaDiagnostics.read(data, PREFIX).isEmpty());
    }
}
