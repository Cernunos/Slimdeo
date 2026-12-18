// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FfmpegSvtRecipeTest {
    @ParameterizedTest
    @CsvSource({"3840, 2160, true, true, iec61966-2-1, 6, lp=2:tune=0",
        "3840, 2160, false, true, iec61966-2-1, 8, lp=4",
        "3840, 2160, true, false, iec61966-2-1, 8, lp=4",
        "3840, 2160, true, true, bt709, 8, lp=4",
        "1920, 1080, true, true, iec61966-2-1, 8, lp=4",
        "2160, 3840, true, true, iec61966-2-1, 8, lp=4"})
    void selectsTheNativeRecipeOnlyForTheQualifiedUhdPixelPortrait(int width, int height, boolean rotated,
                                                                  boolean verifiedPixelTiming, String transfer,
                                                                  int preset, String parameters) {
        var format = new FfmpegPictureFormat("yuv420p", "tv", "left", width, height);
        var fields = Map.of("codec_name", "hevc", "codec_tag_string", "hvc1", "profile", "Main",
                "pix_fmt", "yuv420p", "color_range", "tv", "color_transfer", transfer,
                "color_space", "bt709", "color_primaries", "bt709");
        var sideData = rotated ? List.of(Map.of("side_data_type", "Display Matrix")) : List.<Map<String, String>>of();
        var video = new ProbeRows.Row("stream", fields, Map.of(), Map.of(), sideData);
        var recipe = FfmpegSvtRecipe.forSource(new FfmpegPictureFormat.Source(format, "mp4", video), verifiedPixelTiming);

        assertEquals(preset, recipe.preset());
        assertEquals(parameters, recipe.parameters(format));
    }
}
