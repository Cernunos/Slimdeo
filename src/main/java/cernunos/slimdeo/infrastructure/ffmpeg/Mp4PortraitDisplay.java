// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.List;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.Tracks;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Recognizes a square-pixel, uncropped MP4 with the exact quarter-turn reported by a phone. */
final class Mp4PortraitDisplay {
    static final List<Integer> MATRIX = List.of(0, -65536, 0, 65536, 0, 0, 0, 0, 1 << 30);

    private Mp4PortraitDisplay() { }

    static QuickTimeDisplay inspect(Tracks tracks, VideoTreatment treatment) throws UnsupportedSourceException {
        Row video = tracks.video();
        if (!isPortraitVideo(video) || treatment.lut().isPresent() || tracks.subtitle().isPresent()
                || !tracks.camera().tracks().isEmpty() || tracks.audio().filter(Mp4PortraitDisplay::isPhoneAudio).isEmpty()) {
            throw unsupported("The rotated MP4 requires square-pixel H.264 BT.709 video and one AAC LC stereo track at 48 kHz.");
        }
        int width = evenDimension(video.field("width"));
        int height = evenDimension(video.field("height"));
        var display = new QuickTimeDisplay(width, height, 0, 0, 0, 0, 90, MATRIX);
        if (!display.matchesSourceSideData(video)) {
            throw unsupported("The rotated MP4 requires a single exact +90 degree track matrix and no aperture or extra video metadata.");
        }
        return display;
    }

    private static boolean isPortraitVideo(Row video) {
        return "h264".equals(video.field("codec_name")) && "avc1".equals(video.field("codec_tag_string"))
                && "yuv420p".equals(video.field("pix_fmt")) && "1:1".equals(video.field("sample_aspect_ratio"))
                && "tv".equals(video.field("color_range")) && "bt709".equals(video.field("color_space"))
                && "bt709".equals(video.field("color_transfer")) && "bt709".equals(video.field("color_primaries"));
    }

    private static boolean isPhoneAudio(Row audio) {
        return FfmpegCopiedAudio.isStereoAac(audio) && "mp4a".equals(audio.field("codec_tag_string"))
                && "48000".equals(audio.field("sample_rate"));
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
        throw unsupported("The rotated MP4 must have positive even dimensions representable in its track header.");
    }

    private static UnsupportedSourceException unsupported(String message) {
        return new UnsupportedSourceException(Reason.UNSUPPORTED_VIDEO_METADATA, message);
    }
}
