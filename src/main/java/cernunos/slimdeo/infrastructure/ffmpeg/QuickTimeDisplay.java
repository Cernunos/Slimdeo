// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.Tracks;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Observes a qualified source presentation and specifies the pixels to encode. */
record QuickTimeDisplay(int rasterWidth, int rasterHeight, int cropTop, int cropBottom, int cropLeft, int cropRight,
                        int rotation, List<Integer> matrix, boolean rotatedMp4) {
    static final String SIDE_DATA_FIELDS = "side_data_type,displaymatrix,rotation,crop_top,crop_bottom,crop_left,crop_right";

    private static final String STREAM_MATRIX = "Display Matrix";
    private static final String STREAM_CROP = "Frame Cropping";
    private static final String FRAME_MATRIX = "3x3 displaymatrix";
    private static final String IDENTIFICATION_SEI = "H.26[45] User Data Unregistered SEI message";
    private static final int RASTER_WIDTH = 1440;
    private static final int RASTER_HEIGHT = 1080;
    private static final int VERTICAL_CROP = 50;
    private static final int HORIZONTAL_CROP = 66;
    private static final int ROTATION = -90;
    private static final int ONE_COORDINATE = 1 << 16;
    private static final int ONE_PROJECTIVE = 1 << 30;
    private static final List<Integer> SOURCE_MATRIX = rotationMatrix(RASTER_HEIGHT * ONE_COORDINATE);

    QuickTimeDisplay {
        matrix = List.copyOf(matrix);
    }

    static boolean hasDisplayData(Row video) {
        return video.sideData().stream().map(QuickTimeDisplay::type)
                .anyMatch(type -> STREAM_MATRIX.equals(type) || STREAM_CROP.equals(type));
    }

    static Optional<QuickTimeDisplay> inspectSource(Path source, Path directory, Row video, VideoTreatment treatment)
            throws IOException, InterruptedException {
        if (hasDisplayData(video)) {
            return inspectSource(source, FfmpegTrackLayout.read(source, directory, false), treatment);
        }
        return Optional.empty();
    }

    static Optional<QuickTimeDisplay> inspectSource(Path source, Tracks tracks, VideoTreatment treatment)
            throws IOException, InterruptedException {
        var display = inspectTrack(tracks, treatment);
        if (display.isPresent()) {
            var geometry = display.orElseThrow();
            if (geometry.rotatedMp4()) {
                QuickTimeDisplayBoxes.verifyRotatedMp4(source, geometry, tracks.video().field("codec_tag_string"),
                        isSlowMotionProfile(tracks) && !isLimitedSrgbPixelProfile(tracks));
            } else {
                QuickTimeDisplayBoxes.verify(source, geometry);
            }
        } else if (isLimitedSrgbPixelProfile(tracks)) {
            Mp4Display.verifyLandscape(source, tracks.video());
        }
        return display;
    }

    static Optional<QuickTimeDisplay> inspectTrack(Tracks tracks, VideoTreatment treatment)
            throws UnsupportedSourceException {
        Row video = tracks.video();
        if (video.sideData().isEmpty()) {
            if (isSlowMotionProfile(tracks) && !isLimitedSrgbPixelProfile(tracks)) {
                throw invalid(Reason.MP4_DISPLAY_PROFILE, "The single-track MP4 profile requires the qualified portrait rotation.");
            }
            return Optional.empty();
        }
        if (tracks.mp4() && hasDisplayData(video)) {
            return Optional.of(Mp4Display.inspect(tracks, treatment));
        }
        if (!hasDisplayData(video) || !tracks.camera().timedProfile().equals(Optional.of(TimedMetadataProfile.QUICKTIME_MEBX))) {
            throw invalid(Reason.UNSUPPORTED_VIDEO_METADATA,
                    "The input has additional video signal metadata outside the qualified profile.");
        }
        requireSourceProfile(tracks, treatment);
        return Optional.of(read(video, SOURCE_MATRIX));
    }

    private static boolean isSlowMotionProfile(Tracks tracks) {
        return tracks.camera().timedProfile().equals(Optional.of(TimedMetadataProfile.PIXEL_SLOW_MOTION));
    }

    private static boolean isLimitedSrgbPixelProfile(Tracks tracks) {
        return isSlowMotionProfile(tracks) && TimedMetadataProfile.hasLimitedSrgbPixelColor(tracks.video().fields());
    }

    boolean matchesCandidate(Row candidate) {
        boolean quarterTurn = Math.abs(rotation) == 90;
        return matchesSize(candidate, quarterTurn ? cleanHeight() : cleanWidth(),
                quarterTurn ? cleanWidth() : cleanHeight(), rotatedMp4) && candidate.sideData().isEmpty();
    }

    boolean matchesSourceSideData(Row video) {
        return video.sideData().size() == 1 && STREAM_MATRIX.equals(type(video.sideData().getFirst()))
                && matchesMatrix(video.sideData().getFirst(), matrix, rotation);
    }

    boolean allowsSourceFrame(Row frame) {
        if (!matchesSize(frame, rasterWidth, rasterHeight, rotatedMp4)) {
            return false;
        }
        boolean foundMatrix = false;
        for (var data : frame.sideData()) {
            if (IDENTIFICATION_SEI.equals(type(data))) {
                continue;
            }
            if (foundMatrix || !FRAME_MATRIX.equals(type(data))
                    || !matchesMatrix(data, matrix, rotation)) {
                return false;
            }
            foundMatrix = true;
        }
        return foundMatrix;
    }

    String filter() {
        String turn = switch (rotation) {
            case 90 -> "transpose=cclock";
            case -90 -> "transpose=clock";
            case 180, -180 -> "hflip,vflip";
            default -> throw new IllegalStateException("Unsupported display rotation: " + rotation);
        };
        return rotatedMp4 ? turn
                : "crop=" + cleanWidth() + ":" + cleanHeight() + ":" + cropLeft + ":" + cropTop + ":exact=1," + turn;
    }

    int cleanWidth() {
        return rasterWidth - cropLeft - cropRight;
    }

    int cleanHeight() {
        return rasterHeight - cropTop - cropBottom;
    }

    private static void requireSourceProfile(Tracks tracks, VideoTreatment treatment) throws UnsupportedSourceException {
        Row video = tracks.video();
        var tags = tracks.camera().tracks().stream().map(track -> track.field("codec_tag_string")).toList();
        var audio = tracks.audio().map(Row::fields).orElse(Map.of());
        if (tracks.mp4() || tracks.matroska() || tracks.subtitle().isPresent() || treatment.lut().isPresent()
                || !"avc1".equals(video.field("codec_tag_string"))
                || !TimedMetadataProfile.QUICKTIME_MEBX.matches(video.fields(), audio, tags)) {
            throw invalid(Reason.QUICKTIME_DISPLAY_PROFILE,
                    "The QuickTime display profile requires H.264 avc1 4:2:0, mono AAC LC at 44.1 kHz, "
                            + "two mebx tracks, and original rendering.");
        }
    }

    private static QuickTimeDisplay read(Row video, List<Integer> expectedMatrix) throws UnsupportedSourceException {
        if (!matchesSize(video, RASTER_WIDTH, RASTER_HEIGHT, false)) {
            throw invalid(Reason.QUICKTIME_DISPLAY_PROFILE,
                    "The QuickTime display profile requires a 1440 × 1080 raster and square pixels.");
        }
        var crop = uniqueSideData(video, STREAM_CROP, Reason.QUICKTIME_DISPLAY_CROP);
        if (!matchesMargins(crop)) {
            throw invalid(Reason.QUICKTIME_DISPLAY_CROP,
                    "The QuickTime display profile requires margins of 66 pixels on either side and 50 pixels above and below.");
        }
        var matrix = uniqueSideData(video, STREAM_MATRIX, Reason.QUICKTIME_DISPLAY_MATRIX);
        if (!matchesMatrix(matrix, expectedMatrix, ROTATION)) {
            throw invalid(Reason.QUICKTIME_DISPLAY_MATRIX,
                    "The QuickTime display matrix is outside the qualified production or presentation layout.");
        }
        if (video.sideData().size() != 2) {
            throw invalid(Reason.QUICKTIME_DISPLAY_PROFILE,
                    "The QuickTime display profile has additional unsupported video metadata.");
        }
        return new QuickTimeDisplay(RASTER_WIDTH, RASTER_HEIGHT, VERTICAL_CROP, VERTICAL_CROP,
                HORIZONTAL_CROP, HORIZONTAL_CROP, ROTATION, expectedMatrix, false);
    }

    private static boolean matchesSize(Row video, int width, int height, boolean rotatedMp4) {
        String aspect = video.field("sample_aspect_ratio");
        return Integer.toString(width).equals(video.field("width"))
                && Integer.toString(height).equals(video.field("height"))
                && (aspect.isEmpty() || "1:1".equals(aspect) || rotatedMp4 && "0:1".equals(aspect));
    }

    private static Map<String, String> uniqueSideData(Row video, String name, Reason reason) throws UnsupportedSourceException {
        var entries = video.sideData().stream().filter(entry -> name.equals(type(entry))).toList();
        if (entries.size() != 1) {
            throw invalid(reason, "The video does not have exactly one " + name + " description.");
        }
        return entries.getFirst();
    }

    private static boolean matchesMargins(Map<String, String> crop) {
        String vertical = Integer.toString(VERTICAL_CROP);
        String horizontal = Integer.toString(HORIZONTAL_CROP);
        return vertical.equals(crop.get("crop_top")) && vertical.equals(crop.get("crop_bottom"))
                && horizontal.equals(crop.get("crop_left")) && horizontal.equals(crop.get("crop_right"));
    }

    static boolean matchesMatrix(Map<String, String> matrix, List<Integer> expected, int rotation) {
        String printed = matrix.getOrDefault("displaymatrix", "");
        if (!Integer.toString(rotation).equals(matrix.get("rotation")) || printed.length() > 300) {
            return false;
        }
        String[] parts = printed.strip().split("\\s+");
        if (parts.length != 12) {
            return false;
        }
        for (int row = 0; row < 3; row++) {
            int offset = row * 4;
            if (!("0000000" + row + ":").equals(parts[offset])) {
                return false;
            }
            for (int column = 0; column < 3; column++) {
                if (!expected.get(row * 3 + column).toString().equals(parts[offset + column + 1])) {
                    return false;
                }
            }
        }
        return true;
    }

    private static List<Integer> rotationMatrix(int translationX) {
        return List.of(0, ONE_COORDINATE, 0, -ONE_COORDINATE, 0, 0, translationX, 0, ONE_PROJECTIVE);
    }

    private static String type(Map<String, String> data) {
        return data.get("side_data_type");
    }

    private static UnsupportedSourceException invalid(Reason reason, String explanation) {
        return new UnsupportedSourceException(reason, explanation);
    }
}
