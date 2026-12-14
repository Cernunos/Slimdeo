// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.Tracks;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Pairs the decoded clock observations with the encoded Picture Timing evidence. */
final class H264FrameClock {
    static final String DECODED_CLOCK = "SMPTE 12-1 timecode";

    private final boolean eligible;
    private long observedClocks;

    H264FrameClock(Tracks tracks, Optional<QuickTimeDisplay> display) {
        eligible = eligible(tracks, display);
    }

    static boolean eligible(Tracks tracks, Optional<QuickTimeDisplay> display) {
        return tracks.mp4() && display.isEmpty() && "h264".equals(tracks.video().field("codec_name"))
                && "avc1".equals(tracks.video().field("codec_tag_string")) && tracks.camera().timedProfile().isEmpty()
                && tracks.camera().tracks().stream().filter(track -> "rtmd".equals(track.field("codec_tag_string"))).count() == 1;
    }

    boolean observeClock(Row frame) {
        if (!eligible || frame.sideData().stream().filter(data -> DECODED_CLOCK.equals(data.get("side_data_type"))).count() != 1) {
            return false;
        }
        observedClocks++;
        return true;
    }

    void requireBitstreamProof(Path source, Path workDirectory, long decodedFrames) throws IOException, InterruptedException {
        if (observedClocks == 0) {
            return;
        }
        if (observedClocks != decodedFrames) {
            throw new UnsupportedSourceException(Reason.UNSUPPORTED_VIDEO_FRAME_METADATA,
                    "The H.264 frame clock is not present exactly once on every decoded frame.");
        }
        FfmpegH264PictureTiming.requireDiscontinuousClockMarkers(source, workDirectory, decodedFrames);
    }
}
