// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Path;
import java.util.Optional;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

/** Source geometry and timing that require the presentation-aware encoder. */
record FfmpegSourcePresentation(Optional<QuickTimeDisplay> display, Optional<QuickTimeVideoTimeline> timeline,
                                boolean pixelAacPacketClock) {
    private static final FfmpegSourcePresentation ORDINARY =
            new FfmpegSourcePresentation(Optional.empty(), Optional.empty(), false);

    static FfmpegSourcePresentation inspect(Path source, Path directory, FfmpegPictureFormat.Source picture,
                                            VideoTreatment treatment) throws IOException, InterruptedException {
        if (!QuickTimeDisplay.hasDisplayData(picture.video()) && !picture.canCarryPixelTimedVideo()) {
            return ORDINARY;
        }
        var tracks = FfmpegTrackLayout.read(source, directory, false);
        var display = QuickTimeDisplay.inspectSource(source, tracks, treatment);
        return new FfmpegSourcePresentation(display, QuickTimeVideoTimeline.inspect(source, tracks, display),
                tracks.camera().requiresPixelTimingProof());
    }

    Optional<FfmpegQuickTimePresentationMux.Terminal> terminal() {
        return timeline.map(source -> {
            var last = source.frames().getLast();
            var ticksPerSecond = BigDecimal.valueOf(source.timescale());
            var offset = BigDecimal.valueOf(last.pts()).divide(ticksPerSecond, MathContext.DECIMAL128);
            var duration = BigDecimal.valueOf(last.duration()).divide(ticksPerSecond, MathContext.DECIMAL128);
            return new FfmpegQuickTimePresentationMux.Terminal(offset, duration, source.frames().size());
        });
    }
}
