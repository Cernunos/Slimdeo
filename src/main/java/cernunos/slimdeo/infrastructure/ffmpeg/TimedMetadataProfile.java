// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.DetectedTrack;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;

/** Layouts qualified for preserving timed metadata tracks as a checked attachment. */
enum TimedMetadataProfile {
    QUICKTIME_MEBX("mebx", 2, "1", "44100"),
    PIXEL_METT("mett", 2, "2", "48000"),
    PIXEL_MOTION_PHOTO("mett", 3, "2", "48000");

    private final String tag;
    private final int requiredTrackCount;
    private final String channels;
    private final String sampleRate;

    TimedMetadataProfile(String tag, int requiredTrackCount, String channels, String sampleRate) {
        this.tag = tag;
        this.requiredTrackCount = requiredTrackCount;
        this.channels = channels;
        this.sampleRate = sampleRate;
    }

    String tag() {
        return tag;
    }

    int requiredTrackCount() {
        return requiredTrackCount;
    }

    boolean isPixel() {
        return this == PIXEL_METT || this == PIXEL_MOTION_PHOTO;
    }

    static Optional<TimedMetadataProfile> detect(List<String> dataTags) {
        if (dataTags.contains(QUICKTIME_MEBX.tag)) {
            return Optional.of(QUICKTIME_MEBX);
        }
        if (dataTags.contains(PIXEL_METT.tag)) {
            return Optional.of(dataTags.size() == PIXEL_MOTION_PHOTO.requiredTrackCount ? PIXEL_MOTION_PHOTO : PIXEL_METT);
        }
        return Optional.empty();
    }

    boolean matches(Map<String, String> video, Map<String, String> audio, List<String> dataTags) {
        return dataTags.equals(Collections.nCopies(requiredTrackCount, tag)) && matchesVideo(video)
                && "aac".equals(audio.get("codec_name")) && "LC".equals(audio.get("profile"))
                && channels.equals(audio.get("channels")) && sampleRate.equals(audio.get("sample_rate"));
    }

    private boolean matchesVideo(Map<String, String> video) {
        if (!"yuv420p".equals(FfmpegPictureFormat.normalizedPixels(video.getOrDefault("pix_fmt", "")))) {
            return false;
        }
        return switch (this) {
            case QUICKTIME_MEBX -> "h264".equals(video.get("codec_name"));
            case PIXEL_METT -> "hevc".equals(video.get("codec_name")) && "hvc1".equals(video.get("codec_tag_string"))
                    && hasPixelColor(video);
            case PIXEL_MOTION_PHOTO -> "h264".equals(video.get("codec_name")) && "avc1".equals(video.get("codec_tag_string"))
                    && "High".equals(video.get("profile")) && hasPixelColor(video);
        };
    }

    private static boolean hasPixelColor(Map<String, String> video) {
        return "pc".equals(video.get("color_range")) && "bt709".equals(video.get("color_transfer"))
                && "bt709".equals(video.get("color_space")) && "bt709".equals(video.get("color_primaries"));
    }

    UnsupportedSourceException unsupportedLayout() {
        return ineligible(switch (this) {
            case QUICKTIME_MEBX -> "The QuickTime profile requires H.264 4:2:0 at 8 bits, mono AAC LC at 44.1 kHz "
                    + "and exactly two boxed timed metadata tracks.";
            case PIXEL_METT -> "The MP4 profile requires full-range BT.709 HEVC hvc1 4:2:0 at 8 bits, "
                    + "stereo AAC LC at 48 kHz and exactly two text timed metadata tracks.";
            case PIXEL_MOTION_PHOTO -> "The Pixel Motion Photo profile requires full-range BT.709 H.264 High avc1 "
                    + "4:2:0 at 8 bits, stereo AAC LC at 48 kHz and exactly three text timed metadata tracks.";
        });
    }

    UnsupportedSourceException ineligible(String explanation) {
        return UnsupportedSourceException.forAdditionalTrack(new DetectedTrack("data", "", tag), explanation);
    }

    UnsupportedSourceException ineligible(String explanation, Exception cause) {
        var failure = ineligible(explanation);
        failure.initCause(cause);
        return failure;
    }
}
