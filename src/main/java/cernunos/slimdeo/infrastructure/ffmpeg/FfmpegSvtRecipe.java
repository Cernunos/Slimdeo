// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

/** Keeps sampling and full encoding on the same SVT preset and rate-distortion settings. */
enum FfmpegSvtRecipe {
    STANDARD(8), UHD_PIXEL_PORTRAIT(6);

    private final int preset;

    FfmpegSvtRecipe(int preset) {
        this.preset = preset;
    }

    int preset() {
        return preset;
    }

    private int parallelism(FfmpegPictureFormat format) {
        return this == UHD_PIXEL_PORTRAIT ? 2 : format.encodingParallelism();
    }

    String parameters(FfmpegPictureFormat format) {
        return "lp=" + parallelism(format) + (this == UHD_PIXEL_PORTRAIT ? ":tune=0" : "");
    }

    static FfmpegSvtRecipe forSource(FfmpegPictureFormat.Source source, boolean verifiedPixelTiming) {
        var picture = source.picture();
        if (verifiedPixelTiming && picture.isUhdOrLarger() && picture.width() > picture.height()
                && QuickTimeDisplay.hasDisplayData(source.video())
                && TimedMetadataProfile.hasLimitedSrgbPixelColor(source.video().fields())) {
            return UHD_PIXEL_PORTRAIT;
        }
        return STANDARD;
    }

    static Recipe read(Path source, Path directory, FfmpegPictureFormat.Source picture)
            throws IOException, InterruptedException {
        var video = picture.video();
        boolean hasDisplay = QuickTimeDisplay.hasDisplayData(video);
        Optional<FfmpegCameraTracks.Metadata> camera = picture.canCarryPixelTimedVideo()
                ? Optional.of(FfmpegTrackLayout.read(source, directory, false).camera()) : Optional.empty();
        var svt = forSource(picture, camera.filter(FfmpegCameraTracks.Metadata::requiresPixelTimingProof).isPresent());
        String id = "svt-av1-420-lp" + svt.parallelism(picture.picture())
                + (picture.usesDemuxerClock() ? "-demux-clock" : "");
        var preset = OptionalInt.of(svt.preset());
        // Change the identity when the native options or picture preparation change.
        if (svt == UHD_PIXEL_PORTRAIT) {
            return new Recipe(preset, Optional.of(id + "-encoded-presentation-v2-pixel"),
                    List.of(38, 32, 26, 20, 17, 15));
        }
        id += hasDisplay ? "-encoded-presentation-v1" : "-v1";
        if (camera.filter(FfmpegCameraTracks.Metadata::hasZeroDurationPixelSamples).isPresent()) {
            return new Recipe(preset, Optional.of(id + "-pixel"), List.of(54, 48, 46, 42, 38, 32, 26, 20, 14));
        }
        if (hasDisplay && "1/600".equals(video.field("time_base"))) {
            var display = QuickTimeDisplay.inspectSource(source, directory, video, VideoTreatment.PRESERVE);
            if (QuickTimeVideoTimeline.inspect(source, display.orElse(null))
                    .filter(QuickTimeVideoTimeline::fractionalCadence).isPresent()) {
                return new Recipe(preset, Optional.of(id + "-fractional")).withAdditionalCrf(12);
            }
        }
        return new Recipe(preset, Optional.of(id));
    }
}
