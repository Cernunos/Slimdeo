// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;

/** Qualifies a camera's H.264 Picture Timing clock markers before transcoding the original bitstream. */
final class FfmpegH264PictureTiming {
    private static final Duration MEDIA_TIMEOUT = Duration.ofHours(6);

    private FfmpegH264PictureTiming() { }

    static void requireDiscontinuousClockMarkers(Path source, Path workDirectory, long decodedFrames)
            throws IOException, InterruptedException {
        // Keep SEI and parameters. The marker proof needs the packet boundaries and SPS, but no slice data.
        var command = List.of("ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "repeat+level+trace", "-xerror",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-i", source.toAbsolutePath().toString(), "-map", "0:v:0", "-c", "copy",
                "-bsf:v", "filter_units=pass_types=6-8,trace_headers", "-f", "null", "-");
        boolean verified = MediaCommands.readCombinedOutput(workDirectory, command, MEDIA_TIMEOUT,
                trace -> H264PictureTiming.onlyDiscontinuousClockMarkers(trace, decodedFrames));
        if (!verified) {
            throw new UnsupportedSourceException(Reason.UNSUPPORTED_VIDEO_FRAME_METADATA,
                    "The H.264 Picture Timing SEI is outside the qualified discontinuous camera clock profile.");
        }
    }
}
