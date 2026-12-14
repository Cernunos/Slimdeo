// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import cernunos.slimdeo.application.conversion.AnalysisBudgetExceededException;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Bounds source access and elapsed work in one indicative excerpt search. */
final class BoundedSampleBudget {
    private static final long MIB = 1024L * 1024;
    private static final int PACKETS_PER_WINDOW = 640;
    private static final long MAX_REFERENCE_BYTES = 192 * MIB;
    private static final long MAX_SOURCE_BYTES = 320 * MIB;
    private static final BigDecimal MAX_PREROLL_SECONDS = BigDecimal.valueOf(6);
    private static final BigDecimal TOLERANCE = BigDecimal.valueOf(1, 3);
    private static final Duration WINDOW_PROBE_TIMEOUT = Duration.ofSeconds(4);
    private static final Duration EXTRACT_TIMEOUT = Duration.ofSeconds(12);
    private static final Duration SEARCH_TIMEOUT = Duration.ofSeconds(90);
    private static final Pattern NATIVE_BYTES = Pattern.compile("\\[AVIOContext @ [^\\]]+\\] Statistics: (\\d+) bytes read,");
    private static final Pattern DECODED_FRAMES = Pattern.compile("Input stream #0:\\d+ \\(video\\):.*? (\\d+) frames decoded;");
    private static final Pattern STORED_FRAMES = Pattern.compile("Output stream #0:0 \\(video\\): (\\d+) frames encoded;");

    private final long deadline = System.nanoTime() + SEARCH_TIMEOUT.toNanos();
    private long sourceBytes;

    Duration remaining() throws AnalysisBudgetExceededException {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0) {
            throw limit("The excerpt search reached its time limit.");
        }
        return Duration.ofNanos(nanos);
    }

    static FfmpegPictureFormat.Source readSource(Path source, Path directory) throws IOException, InterruptedException {
        try {
            return FfmpegPictureFormat.readSource(source, directory, WINDOW_PROBE_TIMEOUT);
        } catch (IOException failure) {
            if (ConversionFailure.isTimeout(failure) || MediaCommands.exceededOutputLimit(failure)) {
                throw new AnalysisBudgetExceededException("The picture metadata probe reached its budget.", failure);
            }
            throw failure;
        }
    }

    void extract(Path source, Path reference, long start, long length, List<String> command)
            throws IOException, InterruptedException {
        var window = window(source, reference.getParent(), start, length);
        var bounded = new ArrayList<>(command);
        bounded.add(1, "-nostats");
        bounded.set(bounded.indexOf("-v") + 1, "verbose");
        bounded.addAll(bounded.size() - 1, List.of("-fs", Long.toString(MAX_REFERENCE_BYTES),
                "-frames:v", Integer.toString(window.expectedFrames() + 1)));
        var report = run(reference.getParent(), bounded, EXTRACT_TIMEOUT);
        checkNativeReads(report);
        if (readCount(DECODED_FRAMES, report.diagnostics()) > PACKETS_PER_WINDOW
                || Files.size(reference) >= MAX_REFERENCE_BYTES) {
            throw limit("An excerpt exceeded the source decoding or temporary file budget.");
        }
        if (Math.abs(readCount(STORED_FRAMES, report.diagnostics()) - window.expectedFrames()) > 1) {
            throw limit("The decoded excerpt does not cover its declared window.");
        }
    }

    private Window window(Path source, Path workspace, long start, long length) throws IOException, InterruptedException {
        var command = FfmpegTrackLayout.probe(source, "-v", "verbose", "-nofind_stream_info", "-max_alloc",
                Long.toString(32 * MIB), "-select_streams", "V:0",
                "-read_intervals", BigDecimal.valueOf(start, 3).toPlainString() + "%+#" + PACKETS_PER_WINDOW,
                "-show_packets", "-show_entries", "packet=pts,duration,size,flags:stream=time_base,start_pts");
        var report = run(workspace, command, WINDOW_PROBE_TIMEOUT);
        checkNativeReads(report);
        return inspectWindow(report.output(), start, length);
    }

    private MediaCommands.DiagnosticReport run(Path directory, List<String> command, Duration timeout)
            throws IOException, InterruptedException {
        Duration remaining = remaining();
        try {
            return MediaCommands.runWithDiagnostics(directory, command,
                    remaining.compareTo(timeout) < 0 ? remaining : timeout);
        } catch (IOException failure) {
            throw classify(failure);
        }
    }

    IOException classify(IOException failure) {
        if (ConversionFailure.isTimeout(failure)) {
            return new AnalysisBudgetExceededException("The bounded excerpt work reached its time limit.", failure);
        }
        if (MediaCommands.exceededOutputLimit(failure)) {
            return new AnalysisBudgetExceededException("The media tool exceeded its bounded diagnostic output.", failure);
        }
        return failure;
    }

    private void checkNativeReads(MediaCommands.DiagnosticReport report) throws AnalysisBudgetExceededException {
        sourceBytes += readCount(NATIVE_BYTES, report.diagnostics());
        if (sourceBytes >= MAX_SOURCE_BYTES) {
            throw limit("The excerpt search exceeded the native source-read budget.");
        }
    }

    static Window inspectWindow(String report, long startMillis, long lengthMillis)
            throws IOException, InterruptedException {
        var packets = new ArrayList<Packet>();
        Row track = null;
        try (var rows = new ProbeRows(report, "packet", "stream")) {
            for (Row row; (row = rows.next()) != null;) {
                if ("packet".equals(row.name())) {
                    packets.add(Packet.read(row));
                } else {
                    track = row;
                }
            }
        }
        if (track == null || packets.isEmpty() || packets.size() > PACKETS_PER_WINDOW) {
            throw limit("The excerpt seek did not produce a bounded packet window.");
        }
        BigDecimal clock = FfmpegTimestamps.timeBase(track);
        BigDecimal start = FfmpegTimestamps.time(track.number("start_pts"), clock).add(BigDecimal.valueOf(startMillis, 3));
        BigDecimal end = start.add(BigDecimal.valueOf(lengthMillis, 3));
        var first = packets.getFirst();
        BigDecimal preroll = start.subtract(FfmpegTimestamps.time(first.pts(), clock));
        if (!first.keyframe() || preroll.compareTo(TOLERANCE.negate()) < 0
                || preroll.compareTo(MAX_PREROLL_SECONDS) > 0) {
            throw limit("The excerpt seek requires a keyframe outside the permitted preroll.");
        }
        return verifyCoverage(packets, clock, start, end);
    }

    private static Window verifyCoverage(List<Packet> packets, BigDecimal clock, BigDecimal start, BigDecimal end)
            throws AnalysisBudgetExceededException {
        packets.sort(Comparator.comparingLong(Packet::pts));
        BigDecimal previousEnd = null;
        int frames = 0;
        long bytes = 0;
        for (Packet packet : packets) {
            BigDecimal pts = FfmpegTimestamps.time(packet.pts(), clock);
            if (pts.compareTo(end.subtract(TOLERANCE)) >= 0) {
                break;
            }
            BigDecimal duration = FfmpegTimestamps.time(packet.duration(), clock);
            if (duration.signum() <= 0 || (previousEnd != null && !FfmpegTimestamps.close(pts, previousEnd, TOLERANCE))) {
                throw limit("The excerpt has an incomplete packet timeline.");
            }
            bytes += packet.bytes();
            if (bytes >= MAX_SOURCE_BYTES) {
                throw limit("The excerpt packet window exceeds the source-read budget.");
            }
            previousEnd = pts.add(duration);
            if (pts.compareTo(start.subtract(TOLERANCE)) >= 0) {
                frames++;
            }
        }
        if (frames == 0 || previousEnd.compareTo(end.subtract(TOLERANCE)) < 0) {
            throw limit("The excerpt does not reach the end of its declared packet window.");
        }
        return new Window(frames);
    }

    private static long readCount(Pattern pattern, String diagnostics) throws AnalysisBudgetExceededException {
        var matcher = pattern.matcher(diagnostics);
        String value = null;
        while (matcher.find()) {
            value = matcher.group(1);
        }
        if (value == null) {
            throw limit("The native tool did not confirm the measured excerpt budget.");
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException failure) {
            throw new AnalysisBudgetExceededException("The native excerpt counter is outside the supported range.", failure);
        }
    }

    private static AnalysisBudgetExceededException limit(String message) {
        return new AnalysisBudgetExceededException(message);
    }

    record Window(int expectedFrames) { }

    private record Packet(long pts, long duration, long bytes, boolean keyframe) {
        private static Packet read(Row row) throws IOException {
            long bytes = row.number("size");
            if (bytes <= 0 || bytes > MAX_SOURCE_BYTES) {
                throw limit("A video packet exceeds the bounded excerpt budget.");
            }
            return new Packet(row.number("pts"), row.number("duration"), bytes, row.field("flags").startsWith("K"));
        }
    }
}
