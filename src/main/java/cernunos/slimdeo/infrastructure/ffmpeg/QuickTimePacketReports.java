// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import cernunos.slimdeo.application.conversion.DetectedTrack;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Proves that the presentation archive accounts for every original boxed sample. */
final class QuickTimePacketReports {
    static final String TAG = "mebx";
    static final String UNEDITED_ENTRY = "data-tracks-unedited.xml";
    private static final long MAX_REPORT_BYTES = 192L * 1024 * 1024;
    private static final Pattern PACKET_HASH = Pattern.compile("SHA256:[0-9a-f]{64}");
    private static final Pattern CLOCK = Pattern.compile("[1-9][0-9]*/[1-9][0-9]*");

    private QuickTimePacketReports() { }

    static void verify(Path presentation, Path media, QuickTimeTimedMetadata source)
            throws IOException, InterruptedException {
        var presented = read(presentation, source, true);
        var unedited = read(media, source, false);
        if (!presented.equals(unedited)) {
            throw ineligible("The QuickTime edit list changes the set, duration or data of the metadata samples.");
        }
    }

    private static PacketReport read(Path file, QuickTimeTimedMetadata source, boolean payloadRequired)
            throws IOException, InterruptedException {
        if (Files.size(file) > MAX_REPORT_BYTES) {
            throw ineligible("The QuickTime packet report exceeds the archive limit.");
        }
        var clocks = new HashMap<Long, TrackClock>();
        var packets = new HashMap<PacketLocation, PacketData>();
        var progress = new HashMap<Long, TrackProgress>();
        try (var rows = ProbeRows.cameraPacketReport(file)) {
            for (Row row; (row = rows.next()) != null; ) {
                if ("stream".equals(row.name())) {
                    addStream(row, clocks);
                } else {
                    addPacket(row, source, payloadRequired, packets, progress);
                }
            }
            verifyCoverage(clocks, progress, source.sampleCounts());
        } catch (UnsupportedSourceException failure) {
            throw failure;
        } catch (IOException | NumberFormatException badReport) {
            throw ineligible("The QuickTime metadata packet report is incomplete or invalid.", badReport);
        }
        return new PacketReport(clocks, packets);
    }

    private static void addStream(Row row, Map<Long, TrackClock> clocks) throws IOException {
        String clock = row.field("time_base");
        long id = Long.decode(row.field("id"));
        if (!TAG.equals(row.field("codec_tag_string")) || !"data".equals(row.field("codec_type"))
                || !CLOCK.matcher(clock).matches()
                || clocks.putIfAbsent(row.number("index"), new TrackClock(id, clock)) != null) {
            throw ineligible("The QuickTime metadata track identity or clock is incomplete.");
        }
    }

    private static void addPacket(Row row, QuickTimeTimedMetadata source, boolean payloadRequired,
                                  Map<PacketLocation, PacketData> packets, Map<Long, TrackProgress> progress)
            throws IOException {
        long track = row.number("stream_index");
        long offset = row.number("pos");
        long size = row.number("size");
        long pts = row.number("pts");
        long dts = row.number("dts");
        long duration = row.number("duration");
        String hash = row.field("data_hash");
        var previous = progress.get(track);
        if (duration <= 0 || !source.containsMediaBytes(offset, size) || !PACKET_HASH.matcher(hash).matches()
                || (payloadRequired && row.field("data").isBlank())
                || (previous != null && (pts < previous.pts() || dts <= previous.dts()))
                || packets.putIfAbsent(new PacketLocation(track, offset), new PacketData(size, duration, hash)) != null) {
            throw ineligible("A QuickTime metadata sample has invalid data, timing or a repeated location.");
        }
        long count = previous == null ? 1 : previous.count() + 1;
        progress.put(track, new TrackProgress(pts, dts, count));
    }

    private static void verifyCoverage(Map<Long, TrackClock> clocks, Map<Long, TrackProgress> progress,
                                       Map<Long, Long> counts) throws UnsupportedSourceException {
        var observed = new HashMap<Long, Long>();
        for (var entry : clocks.entrySet()) {
            var packets = progress.get(entry.getKey());
            if (packets == null || observed.putIfAbsent(entry.getValue().id(), packets.count()) != null) {
                throw ineligible("A QuickTime metadata track is missing its samples or has a repeated identifier.");
            }
        }
        if (!clocks.keySet().equals(progress.keySet()) || !observed.equals(counts)) {
            throw ineligible("The QuickTime metadata samples do not cover the declared sample tables.");
        }
    }

    static UnsupportedSourceException ineligible(String explanation) {
        return UnsupportedSourceException.forAdditionalTrack(new DetectedTrack("data", "", TAG), explanation);
    }

    private static UnsupportedSourceException ineligible(String explanation, Exception cause) {
        var failure = ineligible(explanation);
        failure.initCause(cause);
        return failure;
    }

    private record PacketReport(Map<Long, TrackClock> clocks, Map<PacketLocation, PacketData> packets) { }

    private record TrackClock(long id, String timeBase) { }

    private record TrackProgress(long pts, long dts, long count) { }

    private record PacketLocation(long stream, long offset) { }

    private record PacketData(long size, long duration, String sha256) { }
}
