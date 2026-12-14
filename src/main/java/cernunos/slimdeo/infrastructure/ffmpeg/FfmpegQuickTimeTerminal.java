// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegQuickTimePresentationMux.Terminal;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.close;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.time;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.timeBase;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.tolerance;

/** Restores the source's terminal presentation duration without altering the raster packet timestamps. */
final class FfmpegQuickTimeTerminal {
    private static final Duration PACKET_PROBE_TIMEOUT = Duration.ofMinutes(2);
    // FFmpeg evaluates setts expressions as doubles. A difference of two of these ticks stays exact.
    private static final long MAX_EXACT_TICKS = 1L << 52;

    private FfmpegQuickTimeTerminal() {
    }

    static List<String> options(Path raster, Path report, Terminal expected) throws IOException, InterruptedException {
        // The intermediate has exactly one track. Reading one packet beyond the proof detects unexpected growth.
        var probe = FfmpegTrackLayout.probe(raster, "-select_streams", "v:0",
                "-read_intervals", "%+#" + (expected.frameCount() + 1), "-show_packets", "-show_entries",
                "stream=codec_name,time_base,start_pts:packet=pts,duration");
        MediaCommands.runToFile(raster.getParent(), probe, PACKET_PROBE_TIMEOUT, report);
        return optionsFromReport(report, expected);
    }

    static List<String> optionsFromReport(Path report, Terminal expected) throws IOException, InterruptedException {
        var rasterTerminal = read(report, expected.frameCount());
        requireTerminalPosition(rasterTerminal, expected);
        long duration = durationTicks(expected, rasterTerminal.timeBase());
        if (duration == rasterTerminal.duration()) {
            return List.of();
        }

        // STARTPTS follows the first video packet even when the remux offsets the input clock.
        String expression = "if(eq(PTS-STARTPTS\\," + rasterTerminal.offset() + ")\\," + duration + "\\,DURATION)";
        return List.of("-bsf:v:0", "setts=duration=" + expression);
    }

    private static RasterTerminal read(Path report, long expectedCount) throws IOException, InterruptedException {
        Row stream = null;
        var packets = new PacketBounds();
        try (var rows = new ProbeRows(report, "stream", "packet")) {
            for (Row row; (row = rows.next()) != null; ) {
                if ("packet".equals(row.name())) {
                    packets.add(row);
                } else if (stream == null) {
                    stream = row;
                } else {
                    throw new IOException("The raster MP4 has more than one video stream in its packet report.");
                }
            }
        }
        return packets.finish(stream, expectedCount);
    }

    private static void requireTerminalPosition(RasterTerminal raster, Terminal expected) throws IOException {
        if (!close(time(raster.offset(), raster.timeBase()), expected.frameOffset(), tolerance(raster.timeBase()))) {
            throw new IOException("The raster MP4 lost the terminal presentation timestamp.");
        }
    }

    private static long durationTicks(Terminal expected, BigDecimal timeBase) throws IOException {
        long ticks;
        try {
            ticks = expected.duration().divide(timeBase, 0, RoundingMode.HALF_UP).longValueExact();
        } catch (ArithmeticException failure) {
            throw new IOException("The raster MP4 cannot represent the terminal presentation duration.", failure);
        }
        if (ticks <= 0 || ticks > MAX_EXACT_TICKS || !close(time(ticks, timeBase), expected.duration(), tolerance(timeBase))) {
            throw new IOException("The raster MP4 cannot represent the terminal presentation duration.");
        }
        return ticks;
    }

    private record RasterTerminal(long offset, long duration, BigDecimal timeBase) { }

    private static final class PacketBounds {
        private long count;
        private long first;
        private long last;
        private long duration;
        private boolean duplicateLast;

        void add(Row packet) throws IOException {
            long pts = packet.number("pts");
            if (pts < -MAX_EXACT_TICKS || pts > MAX_EXACT_TICKS) {
                throw new IOException("A raster MP4 packet timestamp is outside the exact range of the remux tool.");
            }
            if (count == 0) {
                first = pts;
                recordLast(packet, pts);
            } else if (pts < first) {
                throw new IOException("The first raster packet does not start the video presentation.");
            } else if (pts > last) {
                recordLast(packet, pts);
            } else if (pts == last) {
                duplicateLast = true;
            }
            count++;
        }

        private void recordLast(Row packet, long pts) throws IOException {
            last = pts;
            duration = packet.field("duration").isEmpty() ? 0 : packet.number("duration");
            duplicateLast = false;
        }

        RasterTerminal finish(Row stream, long expectedCount) throws IOException {
            if (stream == null || !"av1".equals(stream.field("codec_name")) || count != expectedCount) {
                throw new IOException("The raster MP4 does not contain one AV1 packet per proven source image.");
            }
            if (duplicateLast || duration < 0 || stream.number("start_pts") != first) {
                throw new IOException("The raster MP4 does not have unambiguous presentation bounds.");
            }
            return new RasterTerminal(last - first, duration, timeBase(stream));
        }
    }
}
