// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.inspection;

import java.math.BigDecimal;
import java.net.URL;
import java.net.URLClassLoader;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.inspection.MediaDiagnostic.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MediaDiagnosticTest {
    @Test
    void initializesTheFieldEnumBeforeReadingAnyMediaDiagnostic() throws Exception {
        URL classes = MediaDiagnostic.class.getProtectionDomain().getCodeSource().getLocation();
        try (var loader = new URLClassLoader(new URL[] { classes }, ClassLoader.getPlatformClassLoader())) {
            assertTrue(Class.forName(Field.class.getName(), true, loader).isEnum());
        }
    }

    @Test
    void retainsTechnicalVideoFactsCanonicalMatrixAndDeclaredTrackTiming() {
        var timing = new VideoInfo.StreamTiming(Optional.of(new BigDecimal("29.97002997002997")),
                Optional.of(new VideoInfo.TimeBase(1, 90_000)), OptionalLong.of(-1_024), OptionalLong.of(186_728),
                OptionalLong.of(62));
        var track = new VideoInfo.Track(OptionalInt.of(1), "audio", "aac", "mp4a", "LC", OptionalInt.of(2),
                OptionalInt.of(48_000), "stereo", OptionalInt.empty(), Optional.empty(), Optional.empty(), timing);
        var display = new VideoInfo.DisplayData(List.of("Display Matrix", "Frame Cropping"), OptionalInt.of(-90),
                List.of(0, 65536, 0, -65536, 0, 0, 1080 * 65536, 0, 1 << 30));
        var details = new VideoInfo.Details("High", Optional.of(new BigDecimal("29.93")), "progressive", "bt709",
                "bt709", "bt709", "tv", "1:1", display, List.of(track), 0);
        var info = new VideoInfo("h264", 1920, 1080, "yuv420p", Optional.of(Duration.ofMillis(2112)), 4_749_222,
                Optional.of(details), "mov,mp4,m4a,3gp,3g2,mj2");

        var diagnostic = MediaDiagnostic.from(info);
        assertEquals("iso-bmff", diagnostic.video().get(Field.CONTAINER));
        assertEquals("4749222", diagnostic.video().get(Field.FILE_SIZE_BYTES));
        assertEquals("2112", diagnostic.video().get(Field.DURATION_MS));
        assertEquals("1", diagnostic.video().get(Field.TRACK_COUNT));
        assertEquals("tv", diagnostic.video().get(Field.COLOR_RANGE));
        assertEquals("29.93", diagnostic.video().get(Field.AVERAGE_FRAME_RATE));
        assertEquals("display_matrix,frame_cropping", diagnostic.video().get(Field.SIDE_DATA));
        assertEquals("0,65536,0,-65536,0,0,70778880,0,1073741824", diagnostic.video().get(Field.DISPLAY_MATRIX));
        assertEquals(Map.ofEntries(Map.entry(Field.STREAM_INDEX, "1"), Map.entry(Field.TRACK_TYPE, "audio"),
                Map.entry(Field.CODEC, "aac"), Map.entry(Field.CODEC_TAG, "mp4a"), Map.entry(Field.PROFILE, "LC"),
                Map.entry(Field.CHANNELS, "2"), Map.entry(Field.CHANNEL_LAYOUT, "stereo"),
                Map.entry(Field.SAMPLE_RATE, "48000"), Map.entry(Field.TIME_BASE, "1/90000"),
                Map.entry(Field.NOMINAL_FRAME_RATE, "29.97003"), Map.entry(Field.START_PTS, "-1024"),
                Map.entry(Field.DURATION_TS, "186728"), Map.entry(Field.FRAME_COUNT, "62")),
                diagnostic.tracks().getFirst());
    }

    @Test
    void dropsPathsNamesAndOpaqueTokensFromUntrustedInspection() {
        String path = "C:\\Users\\Jane\\family-video.mov";
        String filename = "victory.mov";
        String token = "7d104a914dded25af";
        var display = new VideoInfo.DisplayData(List.of(path, token), OptionalInt.of(90),
                List.of(0, -65536, 0, 65536, 0, 0, 10375957, 0, 1 << 30));
        var track = new VideoInfo.Track(OptionalInt.of(0), "data", token, "JDOE", filename, OptionalInt.empty(),
                OptionalInt.empty(), path, OptionalInt.empty(), Optional.empty(), Optional.empty());
        var details = new VideoInfo.Details(path, Optional.empty(), token, filename, token, path, token, "42:0",
                display, List.of(track), 0);
        var info = new VideoInfo(filename, 1920, 1080, path, Optional.empty(), 12, Optional.of(details), token);

        var diagnostic = MediaDiagnostic.from(info);
        assertEquals("other", diagnostic.video().get(Field.DISPLAY_MATRIX));
        assertEquals("other", diagnostic.video().get(Field.SIDE_DATA));
        assertFalse(diagnostic.video().containsKey(Field.CONTAINER));
        assertFalse(diagnostic.video().containsKey(Field.CODEC));
        assertFalse(diagnostic.video().containsKey(Field.PIXEL_ASPECT_RATIO));
        assertEquals(Map.of(Field.STREAM_INDEX, "0", Field.TRACK_TYPE, "data"), diagnostic.tracks().getFirst());
        for (String secret : List.of(path, filename, token, "JDOE", "10375957")) {
            assertFalse(diagnostic.toString().contains(secret));
        }
    }

    @Test
    void validatesPersistedMapsAndLimitsNumberOfRetainedTracks() {
        var raw = new EnumMap<Field, String>(Field.class);
        raw.put(Field.CODEC, "h264");
        raw.put(Field.PROFILE, "=HYPERLINK(\"file:///alice/summer.mov\")");
        raw.put(Field.AVERAGE_FRAME_RATE, "00029.970000");
        raw.put(Field.WIDTH, "9223372036854775808");
        raw.put(Field.SIDE_DATA, "display_matrix,person7782,/tmp/private");
        raw.put(Field.DISPLAY_ROTATION, "90");
        raw.put(Field.DISPLAY_MATRIX, "0,-65536,0,65536,0,0,33333333,0,1073741824");
        raw.put(Field.TRACK_COUNT, "100");
        raw.put(Field.CHANNEL_LAYOUT, "stereo");
        var rawTrack = new EnumMap<Field, String>(Field.class);
        rawTrack.put(Field.STREAM_INDEX, "0003");
        rawTrack.put(Field.CODEC_TAG, "NAME");
        rawTrack.put(Field.CODEC, "aac");
        rawTrack.put(Field.TIME_BASE, "001/000048000");
        rawTrack.put(Field.DURATION_TS, "-99");
        rawTrack.put(Field.FRAME_COUNT, "1234567890123456789");
        var tracks = new ArrayList<Map<Field, String>>(java.util.Collections.nCopies(100, rawTrack));

        var diagnostic = new MediaDiagnostic(raw, tracks);
        raw.clear();
        rawTrack.clear();
        tracks.clear();
        assertEquals(Map.of(Field.CODEC, "h264", Field.AVERAGE_FRAME_RATE, "29.97", Field.SIDE_DATA, "display_matrix",
                Field.DISPLAY_ROTATION, "90", Field.TRACK_COUNT, "100"), diagnostic.video());
        assertEquals(MediaDiagnostic.MAX_TRACKS, diagnostic.tracks().size());
        assertTrue(diagnostic.tracks().stream().allMatch(track -> track.equals(Map.of(Field.CODEC, "aac",
                Field.STREAM_INDEX, "3", Field.TIME_BASE, "1/48000"))));
        assertThrows(UnsupportedOperationException.class, () -> diagnostic.video().clear());
        assertThrows(UnsupportedOperationException.class, () -> diagnostic.tracks().getFirst().clear());
        assertThrows(UnsupportedOperationException.class, () -> diagnostic.tracks().clear());
    }
}
