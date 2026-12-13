// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import cernunos.slimdeo.domain.conversion.WorkspaceForecast.Profile;
import cernunos.slimdeo.domain.conversion.WorkspaceForecast.Sample;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Maps inspected stream metadata after the MKV size projection succeeded. */
final class FfmpegWorkspaceSample {
    private FfmpegWorkspaceSample() { }

    static Optional<Sample> from(Row video, Optional<Row> audio, boolean mp4, boolean matroska,
                                 long frames, Duration duration) {
        Profile profile;
        if (mp4 && audio.isEmpty()) {
            profile = Profile.H264_MP4_SILENT;
        } else if (matroska && audio.filter(track -> "32000".equals(track.field("sample_rate"))).isPresent()) {
            profile = Profile.H264_MATROSKA_AAC_32_KHZ;
        } else {
            return Optional.empty();
        }
        try {
            return Optional.of(new Sample(profile, frames, duration,
                    Math.toIntExact(video.number("width")), Math.toIntExact(video.number("height"))));
        } catch (IOException | IllegalArgumentException | ArithmeticException unavailable) {
            return Optional.empty();
        }
    }
}
