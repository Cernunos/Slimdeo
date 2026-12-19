// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.DetectedTrack;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;

/** Layouts qualified for preserving timed metadata tracks as a checked attachment. */
enum TimedMetadataProfile {
    QUICKTIME_MEBX("mebx", 2, "1", "44100"),
    PIXEL_METT("mett", 2, "2", "48000"),
    PIXEL_MOTION_PHOTO("mett", 3, "2", "48000"),
    PIXEL_SLOW_MOTION("mett", 1, "2", "48000");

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
        return PIXEL_METT.tag.equals(tag);
    }

    static Optional<TimedMetadataProfile> detect(List<String> dataTags) {
        if (dataTags.contains(QUICKTIME_MEBX.tag)) {
            return Optional.of(QUICKTIME_MEBX);
        }
        if (dataTags.contains(PIXEL_METT.tag)) {
            return Optional.of(switch (dataTags.size()) {
                case 1 -> PIXEL_SLOW_MOTION;
                case 3 -> PIXEL_MOTION_PHOTO;
                default -> PIXEL_METT;
            });
        }
        return Optional.empty();
    }

    boolean matches(Map<String, String> video, Map<String, String> audio, List<String> dataTags) {
        return dataTags.equals(Collections.nCopies(requiredTrackCount, tag)) && matchesVideo(video)
                && "aac".equals(audio.get("codec_name")) && "LC".equals(audio.get("profile"))
                && channels.equals(audio.get("channels")) && matchesAudioRate(video, audio);
    }

    private boolean matchesAudioRate(Map<String, String> video, Map<String, String> audio) {
        return sampleRate.equals(audio.get("sample_rate"))
                || (this == PIXEL_SLOW_MOTION && hasLimitedSrgbPixelColor(video)
                && "mp4a".equals(audio.get("codec_tag_string")) && "stereo".equals(audio.get("channel_layout"))
                && "24000".equals(audio.get("sample_rate")));
    }

    void requireLayout(Map<String, String> video, Map<String, String> audio, List<String> dataTags)
            throws UnsupportedSourceException {
        if (this == PIXEL_SLOW_MOTION && isHevcMp4(video) && !hasPixelColor(video) && !hasLimitedSrgbPixelColor(video)) {
            throw new UnsupportedSourceException(Reason.MP4_COLOR_DECLARATION,
                    "The single-track MP4 requires a qualified color declaration in the video stream and container.");
        }
        if (!matches(video, audio, dataTags)) {
            throw unsupportedLayout();
        }
    }

    private boolean matchesVideo(Map<String, String> video) {
        if (!"yuv420p".equals(FfmpegPictureFormat.normalizedPixels(video.getOrDefault("pix_fmt", "")))) {
            return false;
        }
        return switch (this) {
            case QUICKTIME_MEBX -> "h264".equals(video.get("codec_name"));
            case PIXEL_METT -> isHevcMp4(video) && hasPixelColor(video);
            case PIXEL_SLOW_MOTION -> hasSingleMettColorProfile(video);
            case PIXEL_MOTION_PHOTO -> "h264".equals(video.get("codec_name")) && "avc1".equals(video.get("codec_tag_string"))
                    && "High".equals(video.get("profile")) && hasPixelColor(video);
        };
    }

    private static boolean isHevcMp4(Map<String, String> video) {
        return "hevc".equals(video.get("codec_name")) && "hvc1".equals(video.get("codec_tag_string"));
    }

    private static boolean hasSingleMettColorProfile(Map<String, String> video) {
        return hasLimitedSrgbPixelColor(video)
                || (isHevcMp4(video) && "Main".equals(video.get("profile")) && hasPixelColor(video));
    }

    private static boolean hasPixelColor(Map<String, String> video) {
        return "pc".equals(video.get("color_range")) && "bt709".equals(video.get("color_transfer"))
                && "bt709".equals(video.get("color_space")) && "bt709".equals(video.get("color_primaries"));
    }

    static boolean hasLimitedSrgbPixelColor(Map<String, String> video) {
        return isHevcMp4(video) && "Main".equals(video.get("profile")) && "yuv420p".equals(video.get("pix_fmt"))
                && "tv".equals(video.get("color_range")) && "iec61966-2-1".equals(video.get("color_transfer"))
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
            case PIXEL_SLOW_MOTION -> "The single-track MP4 requires qualified SDR HEVC Main hvc1 4:2:0 at 8 bits, "
                    + "one timed metadata track synchronized with the video, and stereo AAC LC at 48 kHz "
                    + "or at 24 kHz for limited-range sRGB video.";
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
