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

/** Recognizes an uncropped MP4 with a pure quarter-turn or half-turn display matrix. */
final class Mp4Display {
    static final List<Integer> COUNTERCLOCKWISE_MATRIX = List.of(0, -65536, 0, 65536, 0, 0, 0, 0, 1 << 30);
    private static final List<Integer> CLOCKWISE_MATRIX = List.of(0, 65536, 0, -65536, 0, 0, 0, 0, 1 << 30);
    private static final List<Integer> HALF_TURN_MATRIX = List.of(-65536, 0, 0, 0, -65536, 0, 0, 0, 1 << 30);
    private static final Map<Integer, List<Integer>> MATRICES = Map.of(90, COUNTERCLOCKWISE_MATRIX, -90, CLOCKWISE_MATRIX,
            180, HALF_TURN_MATRIX, -180, HALF_TURN_MATRIX);

    private Mp4Display() { }

    static void verifyLandscape(Path source, Row video) throws IOException, InterruptedException {
        if (!"1:1".equals(video.field("sample_aspect_ratio"))) {
            throw new UnsupportedSourceException(Reason.MP4_DISPLAY_PROFILE,
                    "The single-track MP4 requires square pixels.");
        }
        QuickTimeDisplayBoxes.verifyLandscapeMp4(source, evenDimension(video.field("width")),
                evenDimension(video.field("height")), video.field("codec_tag_string"));
    }

    static QuickTimeDisplay inspect(Tracks tracks, VideoTreatment treatment) throws UnsupportedSourceException {
        Row video = tracks.video();
        var pixelProfile = tracks.camera().timedProfile().filter(TimedMetadataProfile::isPixel);
        if (!supportsProfile(tracks, pixelProfile) || treatment.lut().isPresent() || tracks.subtitle().isPresent()
                || tracks.audio().filter(Mp4Display::supportsAudio).isEmpty()) {
            throw new UnsupportedSourceException(Reason.MP4_DISPLAY_PROFILE,
                    "The rotated MP4 requires a qualified square-pixel video and metadata profile, "
                            + "one qualified AAC LC stereo track, and original rendering.");
        }
        int width = evenDimension(video.field("width"));
        int height = evenDimension(video.field("height"));
        var rotations = pixelProfile.isPresent() ? Map.of(-90, CLOCKWISE_MATRIX) : MATRICES;
        return rotations.entrySet().stream()
                .map(turn -> new QuickTimeDisplay(width, height, 0, 0, 0, 0, turn.getKey(), turn.getValue(), true))
                .filter(display -> display.matchesSourceSideData(video))
                .findFirst()
                .orElseThrow(() -> new UnsupportedSourceException(Reason.MP4_DISPLAY_MATRIX,
                        "The rotated MP4 requires a single pure quarter-turn or half-turn and no extra video metadata."));
    }

    private static boolean supportsProfile(Tracks tracks, Optional<TimedMetadataProfile> pixelProfile) {
        Row video = tracks.video();
        if (pixelProfile.isPresent()) {
            var dataTags = tracks.camera().tracks().stream().map(row -> row.field("codec_tag_string")).toList();
            return "1:1".equals(video.field("sample_aspect_ratio"))
                    && pixelProfile.orElseThrow().matches(video.fields(), tracks.audio().map(Row::fields).orElse(Map.of()), dataTags);
        }
        return tracks.camera().tracks().isEmpty()
                && "h264".equals(video.field("codec_name")) && "avc1".equals(video.field("codec_tag_string"))
                && "yuv420p".equals(video.field("pix_fmt"))
                && List.of("1:1", "", "0:1").contains(video.field("sample_aspect_ratio"))
                && hasSupportedColor(video);
    }

    private static boolean hasSupportedColor(Row video) {
        String range = FfmpegPictureFormat.effectiveRange(video.field("pix_fmt"), video.field("color_range"), true);
        var color = List.of(video.field("color_space"), video.field("color_transfer"), video.field("color_primaries"));
        return "tv".equals(range) && (color.equals(List.of("bt709", "bt709", "bt709"))
                || color.equals(List.of("", "", "")));
    }

    private static boolean supportsAudio(Row audio) {
        return FfmpegCopiedAudio.isStereoAac(audio) && "mp4a".equals(audio.field("codec_tag_string"))
                && List.of("24000", "48000").contains(audio.field("sample_rate"));
    }

    private static int evenDimension(String field) throws UnsupportedSourceException {
        try {
            int dimension = Integer.parseInt(field);
            if (dimension > 0 && dimension <= 32767 && dimension % 2 == 0) {
                return dimension;
            }
        } catch (NumberFormatException ignored) {
            // Report the same geometry restriction for missing and out-of-profile dimensions.
        }
        throw new UnsupportedSourceException(Reason.MP4_DISPLAY_MATRIX,
                "The rotated MP4 must have positive even dimensions representable in its track header.");
    }
}
