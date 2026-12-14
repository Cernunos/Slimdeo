// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.Tracks;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuickTimeDisplayTest {
    private static final String ORIGINAL_MATRIX = """

            00000000:            0       65536           0
            00000001:       -65536           0           0
            00000002:     70778880           0  1073741824
            """;
    private static final String OUTPUT_MATRIX = ORIGINAL_MATRIX.replace("70778880", "0");
    private static final Map<String, String> CROP = Map.of("side_data_type", "Frame Cropping", "crop_top", "50",
            "crop_bottom", "50", "crop_left", "66", "crop_right", "66");
    private static final Map<String, String> STREAM_MATRIX = matrix("Display Matrix", ORIGINAL_MATRIX);
    private static final Map<String, String> GEOMETRY = Map.of("width", "1440", "height", "1080");
    private static final Map<String, String> VIDEO = Map.of("width", "1440", "height", "1080", "codec_name", "h264",
            "codec_tag_string", "avc1", "pix_fmt", "yuvj420p");
    private static final Row AAC = row("stream", Map.of("codec_name", "aac", "profile", "LC", "channels", "1",
            "sample_rate", "44100"), List.of());
    private static final Row MEBX = row("stream", Map.of("codec_type", "data", "codec_tag_string", "mebx"), List.of());
    private static final Row METT = row("stream", Map.of("codec_type", "data", "codec_tag_string", "mett"), List.of());
    private static final Row PIXEL_AUDIO = row("stream", Map.of("codec_name", "aac", "codec_tag_string", "mp4a",
            "profile", "LC", "channels", "2", "sample_rate", "48000", "channel_layout", "stereo"), List.of());

    @Test
    void requiresThePresentationInTheStoredPixelsWithoutAContainerTransform() throws Exception {
        var source = inspect(List.of(CROP, STREAM_MATRIX));
        var asMatroska = row("stream", GEOMETRY, List.of(matrix("Display Matrix", OUTPUT_MATRIX), CROP));
        var physicalPixels = Map.of("width", "980", "height", "1308", "sample_aspect_ratio", "1:1");

        assertEquals(1440, source.rasterWidth());
        assertEquals(1080, source.rasterHeight());
        assertEquals(List.of(0, 65536, 0, -65536, 0, 0, 70778880, 0, 1073741824), source.matrix());
        assertEquals("crop=1308:980:66:50:exact=1,transpose=clock", source.filter());
        assertTrue(source.matchesCandidate(row("stream", physicalPixels, List.of())));
        assertFalse(source.matchesCandidate(asMatroska));
        assertFalse(source.matchesCandidate(row("stream", physicalPixels, List.of(matrix("Display Matrix", OUTPUT_MATRIX)))));
        assertFalse(source.matchesCandidate(row("stream", Map.of("width", "1308", "height", "980"), List.of())));
        assertThrows(UnsupportedOperationException.class, () -> source.matrix().add(1));
    }

    @Test
    void treatsOrdinaryProfilesWithoutDisplaySideDataAsUnchanged() throws Exception {
        var source = row("stream", VIDEO, List.of());
        assertFalse(QuickTimeDisplay.hasDisplayData(source));
        assertTrue(QuickTimeDisplay.inspectTrack(tracks(source, AAC, List.of()), VideoTreatment.PRESERVE).isEmpty());
    }

    @Test
    void distinguishesFrameMetadataFromTrackDisplayMetadata() {
        var source = row("stream", VIDEO, List.of());
        var frame = row("frame", VIDEO, List.of(Map.of("side_data_type", "Display orientation")));

        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> FfmpegPictureChecks.requireSourceFrame(frame, source, true, Optional.empty()));
        assertEquals(Reason.UNSUPPORTED_VIDEO_FRAME_METADATA, refusal.reason());
    }

    @ParameterizedTest
    @ValueSource(strings = {"crop_top", "crop_bottom", "crop_left", "crop_right"})
    void refusesAnUnknownOrDifferentMargin(String field) {
        var changed = new HashMap<>(CROP);
        changed.put(field, "0");
        assertRefusal(Reason.QUICKTIME_DISPLAY_CROP, List.of(changed, STREAM_MATRIX));
        changed.remove(field);
        assertRefusal(Reason.QUICKTIME_DISPLAY_CROP, List.of(changed, STREAM_MATRIX));
    }

    @Test
    void refusesAbsentOrRepeatedCropAndRotationEntries() {
        assertRefusal(Reason.QUICKTIME_DISPLAY_CROP, List.of(STREAM_MATRIX));
        assertRefusal(Reason.QUICKTIME_DISPLAY_CROP, List.of(CROP, CROP, STREAM_MATRIX));
        assertRefusal(Reason.QUICKTIME_DISPLAY_MATRIX, List.of(CROP));
        assertRefusal(Reason.QUICKTIME_DISPLAY_MATRIX, List.of(CROP, STREAM_MATRIX, STREAM_MATRIX));
    }

    @Test
    void readsAllNineMatrixElementsIndependentlyOfTheReportedAngle() {
        var changed = List.of(ORIGINAL_MATRIX.replace("-65536", "65536"),
                ORIGINAL_MATRIX.replace("1073741824", "1073741823"),
                ORIGINAL_MATRIX.replace("70778880", "70778881"),
                ORIGINAL_MATRIX.replace("00000001:", "00000002:"),
                ORIGINAL_MATRIX.replace("65536", "32768"));
        for (String invalid : changed) {
            assertRefusal(Reason.QUICKTIME_DISPLAY_MATRIX, List.of(CROP, matrix("Display Matrix", invalid)));
        }
        var unknownAngle = Map.of("side_data_type", "Display Matrix", "rotation", "90", "displaymatrix", ORIGINAL_MATRIX);
        assertRefusal(Reason.QUICKTIME_DISPLAY_MATRIX, List.of(CROP, unknownAngle));
    }

    @Test
    void refusesDisplayOutsideTheTwoMebxProfileAndSquareRaster() {
        var withDisplay = row("stream", VIDEO, List.of(CROP, STREAM_MATRIX));
        var noMetadata = assertThrows(UnsupportedSourceException.class,
                () -> QuickTimeDisplay.inspectTrack(tracks(withDisplay, AAC, List.of()), VideoTreatment.PRESERVE));
        assertEquals(Reason.UNSUPPORTED_VIDEO_METADATA, noMetadata.reason());
        var stereo = row("stream", Map.of("codec_name", "aac", "profile", "LC", "channels", "2", "sample_rate", "44100"), List.of());
        var wrongAudio = assertThrows(UnsupportedSourceException.class,
                () -> QuickTimeDisplay.inspectTrack(tracks(withDisplay, stereo, List.of(MEBX, MEBX)), VideoTreatment.PRESERVE));
        assertEquals(Reason.QUICKTIME_DISPLAY_PROFILE, wrongAudio.reason());

        var otherRatio = new HashMap<>(VIDEO);
        otherRatio.put("sample_aspect_ratio", "4:3");
        var anamorphic = row("stream", otherRatio, List.of(CROP, STREAM_MATRIX));
        var wrongRatio = assertThrows(UnsupportedSourceException.class,
                () -> QuickTimeDisplay.inspectTrack(tracks(anamorphic, AAC, List.of(MEBX, MEBX)), VideoTreatment.PRESERVE));
        assertEquals(Reason.QUICKTIME_DISPLAY_PROFILE, wrongRatio.reason());
    }

    @Test
    void eachSourceFrameNeedsTheQualifiedMatrixAndNoAdditionalDisplayOverrides() throws Exception {
        var source = inspect(List.of(CROP, STREAM_MATRIX));
        var inputFrame = matrix("3x3 displaymatrix", ORIGINAL_MATRIX);
        var outputFrame = matrix("3x3 displaymatrix", OUTPUT_MATRIX);

        assertTrue(source.allowsSourceFrame(frame(inputFrame)));
        assertFalse(source.allowsSourceFrame(frame(outputFrame)));
        assertFalse(source.allowsSourceFrame(frame()));
        assertFalse(source.allowsSourceFrame(frame(inputFrame, inputFrame)));
        assertFalse(source.allowsSourceFrame(frame(inputFrame, CROP)));
        assertFalse(source.allowsSourceFrame(row("frame", Map.of("width", "1308", "height", "980"), List.of(inputFrame))));
        var sei = Map.of("side_data_type", "H.26[45] User Data Unregistered SEI message");
        assertTrue(source.allowsSourceFrame(frame(sei, inputFrame)));
    }

    @ParameterizedTest
    @CsvSource({"hevc,hvc1,Main,1920,1080,2", "h264,avc1,High,1024,768,3"})
    void acceptsOnlyTheQualifiedPixelDisplayMatrix(String codec, String tag, String profile, int width, int height, int trackCount)
            throws Exception {
        var fields = Map.ofEntries(Map.entry("codec_name", codec), Map.entry("codec_tag_string", tag),
                Map.entry("profile", profile), Map.entry("width", Integer.toString(width)), Map.entry("height", Integer.toString(height)),
                Map.entry("pix_fmt", "yuvj420p"), Map.entry("sample_aspect_ratio", "1:1"), Map.entry("color_range", "pc"),
                Map.entry("color_primaries", "bt709"), Map.entry("color_transfer", "bt709"), Map.entry("color_space", "bt709"));
        var exact = row("stream", fields, List.of(matrix("Display Matrix", OUTPUT_MATRIX)));
        var display = QuickTimeDisplay.inspectTrack(pixelTracks(exact, trackCount), VideoTreatment.PRESERVE).orElseThrow();
        assertEquals("transpose=clock", display.filter());
        assertTrue(display.allowsSourceFrame(row("frame", fields, List.of(matrix("3x3 displaymatrix", OUTPUT_MATRIX)))));
        assertTrue(display.matchesCandidate(row("stream", Map.of("width", Integer.toString(height),
                "height", Integer.toString(width), "sample_aspect_ratio", "1:1"), List.of())));

        var translated = row("stream", fields, List.of(STREAM_MATRIX));
        var invalidMatrix = assertThrows(UnsupportedSourceException.class,
                () -> QuickTimeDisplay.inspectTrack(pixelTracks(translated, trackCount), VideoTreatment.PRESERVE));
        assertEquals(Reason.MP4_DISPLAY_MATRIX, invalidMatrix.reason());

        var wrongProfile = assertThrows(UnsupportedSourceException.class,
                () -> QuickTimeDisplay.inspectTrack(pixelTracks(exact, 0), VideoTreatment.PRESERVE));
        assertEquals(Reason.MP4_DISPLAY_PROFILE, wrongProfile.reason());
    }

    private static QuickTimeDisplay inspect(List<Map<String, String>> sideData) throws UnsupportedSourceException {
        var withDisplay = row("stream", VIDEO, sideData);
        return QuickTimeDisplay.inspectTrack(tracks(withDisplay, AAC, List.of(MEBX, MEBX)), VideoTreatment.PRESERVE)
                .orElseThrow();
    }

    private static void assertRefusal(Reason reason, List<Map<String, String>> sideData) {
        var refusal = assertThrows(UnsupportedSourceException.class, () -> inspect(sideData));
        assertEquals(reason, refusal.reason());
    }

    private static Tracks tracks(Row video, Row audio, List<Row> data) {
        return new Tracks(video, Optional.of(audio), Optional.empty(), false, false, Optional.empty(), "0",
                new FfmpegCameraTracks.Metadata(data, Optional.empty(), Map.of(), Map.of()), List.of());
    }

    private static Tracks pixelTracks(Row video, int count) {
        return new Tracks(video, Optional.of(PIXEL_AUDIO), Optional.empty(), false, true, Optional.empty(), "0",
                new FfmpegCameraTracks.Metadata(Collections.nCopies(count, METT), Optional.empty(), Map.of(), Map.of()),
                List.of());
    }

    @SafeVarargs
    private static Row frame(Map<String, String>... sideData) {
        return row("frame", GEOMETRY, List.of(sideData));
    }

    private static Row row(String name, Map<String, String> fields, List<Map<String, String>> sideData) {
        return new Row(name, fields, Map.of(), Map.of(), sideData);
    }

    private static Map<String, String> matrix(String type, String values) {
        return Map.of("side_data_type", type, "displaymatrix", values, "rotation", "-90");
    }
}
