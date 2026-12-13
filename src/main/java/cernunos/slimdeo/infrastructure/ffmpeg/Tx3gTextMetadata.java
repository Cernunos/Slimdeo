// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import cernunos.slimdeo.application.conversion.DetectedTrack;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.close;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.time;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.timeBase;

/** Qualifies raw text and timing before creating a selectable Matroska UTF-8 subtitle track. */
final class Tx3gTextMetadata {
    private static final Duration TIMEOUT = Duration.ofMinutes(2);
    private static final Pattern LANGUAGE = Pattern.compile("[a-z]{3}");
    private static final Pattern MARKUP = Pattern.compile("[<>{}\\\\]|-->|&(?:#[xX]?[0-9a-fA-F]+|[a-zA-Z]+);");
    private static final BigDecimal DECIMAL_PRECISION = new BigDecimal("0.000000001");
    private static final long LAST_SUBRIP_MILLISECOND = 359_999_999L;
    private static final String PACKETS =
            "packet=stream_index,pts,dts,duration,size,pos,flags,data_hash:packet_side_data=side_data_type";

    private Tx3gTextMetadata() { }

    static Track read(Path source, Path directory, Row subtitle) throws IOException, InterruptedException {
        try {
            long trackId = Long.decode(subtitle.field("id"));
            long stream = subtitle.number("index");
            var table = Tx3gSampleTable.read(source, trackId);
            if (!("1/" + table.clock()).equals(subtitle.field("time_base"))) {
                throw invalid("The MP4 timed text clock disagrees with the original sample table.");
            }
            var flags = trackFlags(subtitle);
            var raw = readRawCues(source, directory, stream, table);
            var edited = readPresentation(source, directory, stream, raw, timeBase(subtitle));
            return new Track(flags.language(), flags.disposition(), edited);
        } catch (UnsupportedSourceException failure) {
            throw failure;
        } catch (IOException | ArithmeticException | NumberFormatException badSubtitle) {
            throw invalid("The MP4 timed text sample tables or presentation could not be verified.", badSubtitle);
        }
    }

    static String decodePlainSample(byte[] sample) throws IOException {
        if (sample.length < Short.BYTES || sample.length - Short.BYTES
                != Short.toUnsignedInt(ByteBuffer.wrap(sample).getShort())) {
            throw invalid("The MP4 timed text sample is truncated or contains presentation modifiers.");
        }
        String text = StandardCharsets.UTF_8.newDecoder()
                .decode(ByteBuffer.wrap(sample, Short.BYTES, sample.length - Short.BYTES)).toString();
        if (text.isEmpty()) {
            return text;
        }
        if (text.codePoints().anyMatch(Tx3gTextMetadata::unsupportedCharacter) || MARKUP.matcher(text).find()) {
            throw invalid("The MP4 timed text sample uses markup or characters outside the plain UTF-8 profile.");
        }
        for (String line : text.split("\n", -1)) {
            if (line.isBlank() || !line.equals(line.strip())) {
                throw invalid("The MP4 timed text sample has blank lines or surrounding whitespace.");
            }
        }
        return text;
    }

    private static boolean unsupportedCharacter(int codePoint) {
        return (Character.isISOControl(codePoint) && codePoint != '\n')
                || codePoint == 0xfeff || codePoint == 0x2028 || codePoint == 0x2029;
    }

    private static Map<Long, RawSample> readRawCues(Path source, Path directory, long stream, Tx3gSampleTable table)
            throws IOException, InterruptedException {
        var packets = readPackets(source, directory, stream, PacketMode.UNEDITED_MP4);
        if (packets.size() != table.samples().size()) {
            throw invalid("The raw MP4 timed text packets do not cover the sample table.");
        }
        var result = new HashMap<Long, RawSample>();
        try (var file = new RandomAccessFile(source.toFile(), "r")) {
            for (int index = 0; index < packets.size(); index++) {
                checkCancelled();
                var sample = table.samples().get(index);
                var packet = packets.get(index);
                if (!packet.identifies(sample)) {
                    throw invalid("An MP4 timed text packet disagrees with its raw sample position or timing.");
                }
                file.seek(sample.position());
                byte[] sampleBytes = new byte[sample.size()];
                file.readFully(sampleBytes);
                result.put(sample.position(), new RawSample(sample, decodePlainSample(sampleBytes)));
            }
        }
        return result;
    }

    private static List<Cue> readPresentation(Path source, Path directory, long stream, Map<Long, RawSample> raw,
                                               BigDecimal clock)
            throws IOException, InterruptedException {
        var cues = new ArrayList<Cue>();
        Long shift = null;
        BigDecimal previousEnd = null;
        for (var packet : readPackets(source, directory, stream, PacketMode.PRESENTED_MP4)) {
            checkCancelled();
            var original = raw.remove(packet.position());
            if (original == null || original.sample().size() != packet.size()) {
                throw invalid("The MP4 timed text presentation duplicates or changes an original sample.");
            }
            if (!original.text().isEmpty()) {
                long offset = Math.subtractExact(packet.pts(), original.sample().pts());
                var cue = new Cue(time(packet.pts(), clock), time(packet.duration(), clock), original.text());
                requireSameCueTimeline(original.sample(), packet, offset, shift, cue, previousEnd);
                cues.add(cue);
                shift = offset;
                previousEnd = cue.end();
            }
        }
        if (cues.isEmpty() || raw.values().stream().anyMatch(sample -> !sample.text().isEmpty())) {
            throw invalid("The MP4 timed text presentation omits events or has no nonempty event.");
        }
        return List.copyOf(cues);
    }

    private static void requireSameCueTimeline(Tx3gSampleTable.Sample sample, Packet presented,
                                               long offset, Long shift, Cue cue, BigDecimal previousEnd)
            throws UnsupportedSourceException {
        if (presented.duration() <= 0 || presented.duration() != sample.duration()
                || (shift != null && shift != offset)
                || (previousEnd != null && cue.start().compareTo(previousEnd) < 0)) {
            throw invalid("The MP4 timed text edit list changes event durations, order or alignment.");
        }
    }

    private static List<Packet> readPackets(Path video, Path directory, long stream, PacketMode mode)
            throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("ffprobe", "-v", "error", "-max_alloc", "67108864",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-select_streams", "s:0"));
        switch (mode) {
            case UNEDITED_MP4 -> command.addAll(List.of("-ignore_editlist", "1"));
            case MATROSKA -> command.addAll(List.of("-show_data_hash", "SHA256"));
            case PRESENTED_MP4 -> { }
        }
        command.addAll(List.of("-show_packets", "-show_entries", PACKETS, "-of", "xml",
                "-i", video.toAbsolutePath().toString()));
        var report = MediaCommands.run(directory, command, TIMEOUT);
        var result = new ArrayList<Packet>();
        try (var rows = new ProbeRows(report, "packet")) {
            for (Row row; (row = rows.next()) != null; ) {
                if (result.size() == Tx3gSampleTable.MAX_SAMPLES) {
                    throw invalid("The timed text packet count exceeds the qualified limit.");
                }
                result.add(readPacket(row, stream));
            }
        }
        return result;
    }

    private static Packet readPacket(Row row, long stream) throws IOException {
        long pts = row.number("pts");
        long duration = row.field("duration").isEmpty() ? 0 : row.number("duration");
        long size = row.number("size");
        long position = row.number("pos");
        if (row.number("stream_index") != stream || row.number("dts") != pts || duration < 0
                || size <= 0 || position < 0 || !"K__".equals(row.field("flags")) || !row.sideData().isEmpty()) {
            throw invalid("A timed text packet has unsupported flags, side data, or timestamps.");
        }
        return new Packet(position, size, pts, duration, row.field("data_hash"));
    }

    private static TrackFlags trackFlags(Row stream) throws UnsupportedSourceException {
        String language = FfmpegCameraTracks.tag(stream, "language").orElse("und");
        if (!LANGUAGE.matcher(language).matches() || !stream.sideData().isEmpty()) {
            throw invalid("The timed text language or side data is outside the qualified profile.");
        }
        for (var flag : stream.disposition().entrySet()) {
            if (!"0".equals(flag.getValue()) && !allowedDisposition(flag)) {
                throw invalid("The timed text disposition is outside the qualified profile.");
            }
        }
        String ordinary = "1".equals(stream.disposition().get("default")) ? "default" : "";
        String forced = "1".equals(stream.disposition().get("forced")) ? "forced" : "";
        String combined = ordinary.isEmpty() ? forced : forced.isEmpty() ? ordinary : ordinary + "+" + forced;
        return new TrackFlags(language, combined.isEmpty() ? "0" : combined);
    }

    private static boolean allowedDisposition(Map.Entry<String, String> flag) {
        return "1".equals(flag.getValue()) && ("default".equals(flag.getKey()) || "forced".equals(flag.getKey()));
    }

    private static long milliseconds(BigDecimal seconds) throws UnsupportedSourceException {
        BigDecimal converted = seconds.movePointRight(3);
        BigDecimal integral = converted.setScale(0, RoundingMode.HALF_UP);
        if (!close(integral, converted, DECIMAL_PRECISION) || integral.signum() < 0
                || integral.compareTo(BigDecimal.valueOf(LAST_SUBRIP_MILLISECOND)) > 0) {
            throw invalid("A timed text event cannot be represented in milliseconds on the Matroska timeline.");
        }
        return integral.longValueExact();
    }

    private static String timestamp(long milliseconds) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d",
                milliseconds / 3_600_000, milliseconds / 60_000 % 60, milliseconds / 1000 % 60, milliseconds % 1000);
    }

    private static String textHash(byte[] bytes) {
        try {
            return "SHA256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static UnsupportedSourceException invalid(String message) {
        return UnsupportedSourceException.forAdditionalTrack(new DetectedTrack("subtitle", "mov_text", "tx3g"), message);
    }

    private static UnsupportedSourceException invalid(String message, Exception cause) {
        var refusal = invalid(message);
        refusal.initCause(cause);
        return refusal;
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Timed text processing cancelled");
        }
    }

    private enum PacketMode { UNEDITED_MP4, PRESENTED_MP4, MATROSKA }

    private record Packet(long position, long size, long pts, long duration, String hash) {
        boolean identifies(Tx3gSampleTable.Sample source) {
            return position == source.position() && size == source.size() && pts == source.pts()
                    && (duration == source.duration() || source.duration() == 0);
        }
    }

    private record RawSample(Tx3gSampleTable.Sample sample, String text) { }

    private record TrackFlags(String language, String disposition) { }

    record Cue(BigDecimal start, BigDecimal duration, String text) {
        BigDecimal end() {
            return start.add(duration);
        }

        CueClock clock(BigDecimal origin) throws UnsupportedSourceException {
            return new CueClock(milliseconds(start.subtract(origin)), milliseconds(end().subtract(origin)));
        }
    }

    private record CueClock(long start, long end) { }

    record Track(String language, String disposition, List<Cue> cues) {
        Track {
            cues = List.copyOf(cues);
        }

        void requireSubRipTimebase(BigDecimal containerStart) throws IOException, InterruptedException {
            for (var cue : cues) {
                checkCancelled();
                cue.clock(containerStart);
            }
        }

        void requireWithin(BigDecimal videoStart, Duration duration) throws UnsupportedSourceException {
            BigDecimal videoEnd = videoStart.add(BigDecimal.valueOf(duration.getSeconds()))
                    .add(BigDecimal.valueOf(duration.getNano(), 9));
            if (cues.getFirst().start().compareTo(videoStart) < 0 || cues.getLast().end().compareTo(videoEnd) > 0) {
                throw invalid("An MP4 timed text event falls outside the video presentation.");
            }
        }

        void writeSubRip(Path output, BigDecimal containerStart) throws IOException, InterruptedException {
            var document = new StringBuilder();
            int index = 0;
            for (var cue : cues) {
                checkCancelled();
                var clock = cue.clock(containerStart);
                document.append(++index).append('\n')
                        .append(timestamp(clock.start())).append(" --> ").append(timestamp(clock.end())).append('\n')
                        .append(cue.text()).append("\n\n");
            }
            Files.writeString(output, document, StandardCharsets.UTF_8);
        }

        boolean matches(Path candidate, Path directory, Row converted, BigDecimal sourceVideoStart,
                        BigDecimal outputVideoStart) throws IOException, InterruptedException {
            try {
                var flags = trackFlags(converted);
                if (!"subrip".equals(converted.field("codec_name")) || !language.equals(flags.language())
                        || !disposition.equals(flags.disposition())) {
                    return false;
                }
                var packets = readPackets(candidate, directory, converted.number("index"), PacketMode.MATROSKA);
                return matchesPackets(packets, timeBase(converted), sourceVideoStart, outputVideoStart);
            } catch (UnsupportedSourceException unsupportedCandidate) {
                return false;
            }
        }

        private boolean matchesPackets(List<Packet> packets, BigDecimal clock, BigDecimal sourceVideoStart,
                                       BigDecimal outputVideoStart) throws InterruptedException {
            if (cues.size() != packets.size()) {
                return false;
            }
            BigDecimal tolerance = FfmpegTimestamps.tolerance(clock);
            for (int index = 0; index < cues.size(); index++) {
                checkCancelled();
                var cue = cues.get(index);
                var packet = packets.get(index);
                byte[] text = cue.text().getBytes(StandardCharsets.UTF_8);
                BigDecimal start = time(packet.pts(), clock).subtract(outputVideoStart);
                BigDecimal duration = time(packet.duration(), clock);
                if (packet.duration() <= 0 || packet.size() != text.length || !textHash(text).equals(packet.hash())
                        || !close(start, cue.start().subtract(sourceVideoStart), tolerance)
                        || !close(duration, cue.duration(), tolerance)
                        || !close(start.add(duration), cue.end().subtract(sourceVideoStart), tolerance)) {
                    return false;
                }
            }
            return true;
        }
    }
}
