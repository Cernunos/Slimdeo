// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimedMetadataProfileTest {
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

    private static Map<String, String> video(String codec, String tag, String profile, String range) {
        return Map.of("codec_name", codec, "codec_tag_string", tag, "profile", profile, "pix_fmt", "yuvj420p",
                "color_range", range, "color_space", "bt709", "color_transfer", "bt709", "color_primaries", "bt709");
    }
}
