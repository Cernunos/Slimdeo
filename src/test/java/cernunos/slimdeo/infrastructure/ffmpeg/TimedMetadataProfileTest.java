// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimedMetadataProfileTest {
    private static final List<String> SINGLE_METT = List.of("mett");
    private static final List<String> TWO_METT = List.of("mett", "mett");
    private static final List<String> THREE_METT = List.of("mett", "mett", "mett");
    private static final Map<String, String> STEREO_AAC = Map.of("codec_name", "aac", "profile", "LC",
            "channels", "2", "sample_rate", "48000");

    @Test
    void admitsTheMotionPhotoProfileWithoutWideningTheExistingHevcProfile() {
        var motionPhoto = video("h264", "avc1", "High", "pc");
        var ordinaryPixel = video("hevc", "hvc1", "Main", "pc");

        assertEquals(TimedMetadataProfile.PIXEL_MOTION_PHOTO, TimedMetadataProfile.detect(THREE_METT).orElseThrow());
        assertEquals(TimedMetadataProfile.PIXEL_METT, TimedMetadataProfile.detect(TWO_METT).orElseThrow());
        assertTrue(FfmpegCameraTracks.supportsSourceCameraProfile(motionPhoto, STEREO_AAC, THREE_METT));
        assertTrue(FfmpegCameraTracks.supportsSourceCameraProfile(ordinaryPixel, STEREO_AAC, TWO_METT));
        assertFalse(FfmpegCameraTracks.supportsSourceCameraProfile(motionPhoto, STEREO_AAC, TWO_METT));
        assertFalse(FfmpegCameraTracks.supportsSourceCameraProfile(ordinaryPixel, STEREO_AAC, THREE_METT));
    }

    @Test
    void refusesDifferentImageAndDataTrackProfiles() {
        var motionPhoto = video("h264", "avc1", "High", "pc");
        assertFalse(FfmpegCameraTracks.supportsSourceCameraProfile(video("h264", "avc1", "Main", "pc"),
                STEREO_AAC, THREE_METT));
        assertFalse(FfmpegCameraTracks.supportsSourceCameraProfile(video("h264", "avc1", "High", "tv"),
                STEREO_AAC, THREE_METT));
        assertFalse(FfmpegCameraTracks.supportsSourceCameraProfile(motionPhoto, STEREO_AAC, List.of("mett", "mett", "rtmd")));
        assertFalse(FfmpegCameraTracks.supportsSourceCameraProfile(motionPhoto, Map.of(), THREE_METT));
    }

    @Test
    void admits24KilohertzStereoOnlyForTheLimitedSrgbSingleMettProfile() {
        var fullRange = video("hevc", "hvc1", "Main", "pc");
        var limitedSrgb = new HashMap<>(video("hevc", "hvc1", "Main", "tv"));
        limitedSrgb.put("pix_fmt", "yuv420p");
        limitedSrgb.put("color_transfer", "iec61966-2-1");
        var audio = new HashMap<>(STEREO_AAC);
        audio.put("codec_tag_string", "mp4a");
        audio.put("channel_layout", "stereo");
        audio.put("sample_rate", "24000");

        assertTrue(FfmpegCameraTracks.supportsSourceCameraProfile(limitedSrgb, audio, SINGLE_METT));
        assertFalse(FfmpegCameraTracks.supportsSourceCameraProfile(fullRange, audio, SINGLE_METT));
        assertFalse(FfmpegCameraTracks.supportsSourceCameraProfile(fullRange, audio, TWO_METT));
        assertFalse(FfmpegCameraTracks.supportsSourceCameraProfile(video("h264", "avc1", "High", "pc"),
                audio, THREE_METT));
        audio.remove("channel_layout");
        assertFalse(FfmpegCameraTracks.supportsSourceCameraProfile(limitedSrgb, audio, SINGLE_METT));
    }

    private static Map<String, String> video(String codec, String tag, String profile, String range) {
        return Map.of("codec_name", codec, "codec_tag_string", tag, "profile", profile, "pix_fmt", "yuvj420p",
                "color_range", range, "color_space", "bt709", "color_transfer", "bt709", "color_primaries", "bt709");
    }
}
