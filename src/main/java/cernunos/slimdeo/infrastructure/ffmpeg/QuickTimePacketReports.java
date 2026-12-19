// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;
import cernunos.slimdeo.infrastructure.ffmpeg.QuickTimeMetadataSampleTables.TerminalSample;

/** Proves that the presentation archive accounts for each original timed sample. */
final class QuickTimePacketReports {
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
            throw source.profile().ineligible("The edit list changes the set, duration or data of the timed metadata samples.");
        }
    }

    private static PacketReport read(Path file, QuickTimeTimedMetadata source, boolean payloadRequired)
            throws IOException, InterruptedException {
        var profile = source.profile();
        if (Files.size(file) > MAX_REPORT_BYTES) {
            throw profile.ineligible("The timed metadata packet report exceeds the archive limit.");
        }
        var clocks = new HashMap<Long, TrackClock>();
        var packets = new HashMap<PacketLocation, PacketData>();
        var progress = new HashMap<Long, TrackProgress>();
        var terminal = new TerminalPackets(source);
        try (var rows = ProbeRows.cameraPacketReport(file)) {
            for (Row row; (row = rows.next()) != null; ) {
                if ("stream".equals(row.name())) {
                    addStream(row, profile, clocks);
                } else if (!terminal.accountFor(row, payloadRequired)) {
                    addPacket(row, source, payloadRequired, packets, progress);
                }
            }
            verifyCoverage(clocks, progress, terminal, source);
        } catch (UnsupportedSourceException failure) {
            throw failure;
        } catch (IOException | NumberFormatException badReport) {
            if (source.synchronizedTiming().isPresent()) {
                throw QuickTimeSynchronizedMetadata.unsupported(badReport);
            }
            throw profile.ineligible("The timed metadata packet report is incomplete or invalid.", badReport);
        }
        return new PacketReport(clocks, packets);
    }

    private static void addStream(Row row, TimedMetadataProfile profile, Map<Long, TrackClock> clocks) throws IOException {
        String clock = row.field("time_base");
        long id = Long.decode(row.field("id"));
        if (!profile.tag().equals(row.field("codec_tag_string")) || !"data".equals(row.field("codec_type"))
                || !CLOCK.matcher(clock).matches()
                || clocks.putIfAbsent(row.number("index"), new TrackClock(id, clock)) != null) {
            throw profile.ineligible("The timed metadata track identity or clock is incomplete.");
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
        long index = previous == null ? 0 : previous.count();
        requireSynchronizedPacket(source, previous, index, pts, dts, duration, payloadRequired);
        long verifiedOrdinal = source.synchronizedTiming().isPresent() ? index : 0;
        if (duration <= 0 || !source.containsMediaBytes(offset, size) || !PACKET_HASH.matcher(hash).matches()
                || (payloadRequired && row.field("data").isBlank())
                || (previous != null && (pts < previous.pts() || dts <= previous.dts()))
                || packets.putIfAbsent(new PacketLocation(track, offset), new PacketData(size, duration, hash, verifiedOrdinal)) != null) {
            throw source.profile().ineligible("A timed metadata sample has invalid data, timing or a repeated location.");
        }
        progress.put(track, new TrackProgress(pts, dts, index + 1));
    }

    private static void requireSynchronizedPacket(QuickTimeTimedMetadata source, TrackProgress previous,
                                                   long index, long pts, long dts, long duration, boolean presented)
            throws UnsupportedSourceException {
        if (source.synchronizedTiming().isPresent()) {
            long previousPts = previous == null ? 0 : previous.pts();
            source.synchronizedTiming().orElseThrow().requirePacket(index, previousPts, pts, dts, duration, presented);
        }
    }

    private static void verifyCoverage(Map<Long, TrackClock> clocks, Map<Long, TrackProgress> progress, TerminalPackets terminal,
                                       QuickTimeTimedMetadata source) throws UnsupportedSourceException {
        var observed = new HashMap<Long, Long>();
        for (var entry : clocks.entrySet()) {
            var packets = progress.get(entry.getKey());
            if (source.synchronizedTiming().isPresent()) {
                source.synchronizedTiming().orElseThrow().requireClock(entry.getValue().timeBase());
            }
            long represented = (packets == null ? 0 : packets.count()) + terminal.covers(entry.getKey(), entry.getValue());
            if (represented == 0 || observed.putIfAbsent(entry.getValue().id(), represented) != null) {
                throw source.profile().ineligible("A timed metadata track is missing its samples or has a repeated identifier.");
            }
        }
        if (!clocks.keySet().containsAll(progress.keySet()) || !observed.equals(source.sampleCounts())) {
            if (source.synchronizedTiming().isPresent()) {
                throw QuickTimeSynchronizedMetadata.unsupported("The reported MP4 timed metadata does not cover the verified timeline.");
            }
            throw source.profile().ineligible("The timed metadata samples do not cover the declared sample tables.");
        }
    }

    /** FFprobe may omit a zero-duration final sample or infer a duration unavailable in the original sample table. */
    private static final class TerminalPackets {
        private final TimedMetadataProfile profile;
        private final Map<Long, TerminalSample> byTrack;
        private final Map<Long, Long> trackByOffset = new HashMap<>();
        private final Map<Long, Long> streamByTrack = new HashMap<>();

        private TerminalPackets(QuickTimeTimedMetadata source) throws UnsupportedSourceException {
            profile = source.profile();
            byTrack = source.terminalSamples();
            for (var entry : byTrack.entrySet()) {
                if (trackByOffset.putIfAbsent(entry.getValue().offset(), entry.getKey()) != null) {
                    throw profile.ineligible("Two zero-duration metadata samples share the same source location.");
                }
            }
        }

        private boolean accountFor(Row row, boolean payloadRequired) throws IOException {
            var track = trackByOffset.get(row.number("pos"));
            if (track == null) {
                return false;
            }
            var sample = byTrack.get(track);
            if (sample.size() != row.number("size") || sample.tick() != row.number("pts") || sample.tick() != row.number("dts")
                    || !sample.hash().equals(row.field("data_hash")) || (payloadRequired && row.field("data").isBlank())
                    || streamByTrack.putIfAbsent(track, row.number("stream_index")) != null) {
                throw profile.ineligible("A reported zero-duration MP4 metadata sample differs from its original data or time.");
            }
            return true;
        }

        private long covers(long stream, TrackClock clock) throws UnsupportedSourceException {
            var sample = byTrack.get(clock.id());
            if (sample == null) {
                return 0;
            }
            if (streamByTrack.getOrDefault(clock.id(), stream) != stream || !clock.timeBase().equals("1/" + sample.timescale())) {
                throw profile.ineligible("A reported zero-duration MP4 metadata sample has a different stream or clock.");
            }
            return 1;
        }
    }

    private record PacketReport(Map<Long, TrackClock> clocks, Map<PacketLocation, PacketData> packets) { }

    private record TrackClock(long id, String timeBase) { }

    private record TrackProgress(long pts, long dts, long count) { }

    private record PacketLocation(long stream, long offset) { }

    private record PacketData(long size, long duration, String sha256, long ordinal) { }
}
