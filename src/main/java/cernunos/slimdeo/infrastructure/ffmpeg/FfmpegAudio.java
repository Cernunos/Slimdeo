// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegCopiedAudio.Proof;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.Tracks;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Qualifies a transcoded track against the samples and timeline presented by its source. */
final class FfmpegAudio {
    static final String STREAM_FIELDS = "codec_name,sample_fmt,sample_rate,channels,channel_layout,bits_per_raw_sample,time_base";
    private static final String FRAME_FIELDS = "frame=pts,duration,pkt_duration,nb_samples,channels,channel_layout";
    private static final BigDecimal MAX_TICK = new BigDecimal("0.001");
    private static final BigDecimal ONE_SAMPLE_TICK = new BigDecimal("1.000000000001");
    private static final Set<String> PCM_CODECS = Set.of("pcm_s8", "pcm_u8", "pcm_s16le", "pcm_s16be",
            "pcm_s24le", "pcm_s24be");
    private static final Map<String, Integer> LAYOUTS = Map.of("mono", 1, "stereo", 2, "3.0", 3, "quad", 4,
            "5.0", 5, "5.1", 6, "6.1", 7, "7.1", 8);
    private static final String PEAK_KEY = "lavfi.astats.Overall.Peak_level=";
    private static final List<String> COPY_OPTIONS = List.of("-c:a", "copy");

    private FfmpegAudio() {
    }

    static List<String> encodingArguments(Path source, Path directory, AudioMode requested, Duration timeout)
            throws IOException, InterruptedException {
        if (requested == AudioMode.COPY) {
            return COPY_OPTIONS;
        }
        Optional<Row> track = firstTrack(source, directory, timeout);
        if (track.isEmpty() || resolvedMode(requested, track.orElseThrow()) == AudioMode.COPY) {
            return COPY_OPTIONS;
        }
        Row audio = track.orElseThrow();
        AudioMode mode = resolvedMode(requested, audio);
        requireTranscodable(audio, mode);
        Signal signal = inspect(source, directory, audio, isAac(audio), timeout);
        if (signal == null) {
            if (requested == AudioMode.AUTO && mayCopyIrregularAac(FfmpegTrackLayout.read(source, directory, false))) {
                return COPY_OPTIONS;
            }
            throw new UnsupportedSourceException(Reason.INVALID_AUDIO_TIMELINE,
                    "The audio start, end or sample sequence is inconsistent.");
        }
        if (isAac(audio)) {
            requireNoClipping(source, directory, signal, timeout);
        }
        var options = new ArrayList<>(List.of("-af", trim(signal), "-dither_method", "none"));
        if (mode == AudioMode.FLAC) {
            Collections.addAll(options, "-c:a", "flac", "-sample_fmt:a", "s32", "-bits_per_raw_sample:a", "24");
        } else {
            Collections.addAll(options, "-c:a", "pcm_s24le");
        }
        return options;
    }

    static AudioMode resolvedMode(AudioMode requested, Row source) {
        if (requested != AudioMode.AUTO) {
            return requested;
        }
        return isAac(source) ? AudioMode.FLAC : AudioMode.COPY;
    }

    static AudioMode resolveForSource(AudioMode requested, boolean packetClock) {
        return requested == AudioMode.AUTO && packetClock ? AudioMode.COPY : requested;
    }

    static Optional<MediaCheck> failedVerification(Path source, Path candidate, Path directory,
                                                    BigDecimal sourceVideoOrigin, BigDecimal candidateVideoOrigin,
                                                    Tracks original, Tracks converted, AudioMode requested, Duration timeout)
            throws IOException, InterruptedException {
        if (original.audio().isEmpty()) {
            return Optional.empty();
        }
        Row audio = original.audio().orElseThrow();
        Row output = converted.audio().orElseThrow();
        boolean packetClock = original.camera().requiresPixelTimingProof()
                || (requested == AudioMode.AUTO && isAac(output) && mayCopyIrregularAac(original)
                    && inspect(source, directory, audio, true, timeout) == null);
        var mode = resolvedMode(resolveForSource(requested, packetClock), audio);
        if (mode != AudioMode.COPY) {
            return compareTranscoded(source, candidate, directory, audio, output, mode,
                    sourceVideoOrigin, candidateVideoOrigin, timeout) ? Optional.empty() : Optional.of(MediaCheck.TRACKS);
        }
        var proof = copyProof(original, audio, packetClock);
        return FfmpegCopiedAudio.matches(source, candidate, directory, audio, output,
                sourceVideoOrigin, candidateVideoOrigin, proof, timeout) ? Optional.empty()
                : Optional.of(proof == Proof.STANDARD ? MediaCheck.TRACKS : MediaCheck.AUDIO_COPY);
    }

    private static boolean mayCopyIrregularAac(Tracks tracks) {
        // The rotated MP4 presentation is independently verified. Preserve its irregular AAC clock
        // in automatic mode only, and independently prove both original packets and decoded samples.
        var video = tracks.video();
        return tracks.mp4() && tracks.camera().tracks().isEmpty() && tracks.subtitle().isEmpty()
                && "h264".equals(video.field("codec_name")) && "avc1".equals(video.field("codec_tag_string"))
                && "yuv420p".equals(video.field("pix_fmt")) && QuickTimeDisplay.hasDisplayData(video)
                && tracks.audio().filter(FfmpegCopiedAudio::isStereoAac)
                        .filter(audio -> List.of("24000", "48000").contains(audio.field("sample_rate"))
                                && ("1/" + audio.field("sample_rate")).equals(audio.field("time_base"))).isPresent();
    }

    private static Proof copyProof(Tracks tracks, Row audio, boolean packetClock) {
        if (!FfmpegCopiedAudio.isStereoAac(audio)) {
            return Proof.STANDARD;
        }
        if (packetClock) {
            return Proof.AAC_PACKET_CLOCK;
        }
        return tracks.mp4() || tracks.matroska() ? Proof.AAC_MP4_OR_MATROSKA : Proof.STANDARD;
    }

    static void requireTranscodable(Row audio, AudioMode mode) throws IOException {
        String codec = audio.field("codec_name");
        if (mode == AudioMode.COPY) {
            return;
        }
        if (!PCM_CODECS.contains(codec) && !isAac(audio)
                && !("flac".equals(codec) && positive(audio, "bits_per_raw_sample") <= 24)) {
            throw new UnsupportedSourceException(Reason.UNSUPPORTED_AUDIO_FORMAT,
                    "Audio conversion supports AAC and integer PCM or FLAC up to 24 bits.");
        }
        int channels = positive(audio, "channels");
        if (!validLayout(layout(audio, channels), channels) || (mode == AudioMode.PCM && channels > 2)) {
            throw new UnsupportedSourceException(Reason.UNSUPPORTED_AUDIO_CHANNELS,
                    "Choose FLAC with a supported channel layout, or copy the original track. PCM output supports mono and stereo.");
        }
    }

    static boolean compareTranscoded(Path source, Path candidate, Path directory, Row before, Row after,
                                     AudioMode mode, BigDecimal sourceVideoStart, BigDecimal candidateVideoStart,
                                     Duration timeout) throws IOException, InterruptedException {
        requireTranscodable(before, mode);
        String expectedCodec = mode == AudioMode.FLAC ? "flac" : "pcm_s24le";
        int channels = positive(before, "channels");
        if (!expectedCodec.equals(after.field("codec_name")) || !"24".equals(after.field("bits_per_raw_sample"))
                || !before.disposition().equals(after.disposition()) || !before.sideData().isEmpty()
                || !after.sideData().isEmpty() || !before.field("sample_rate").equals(after.field("sample_rate"))
                || !before.field("channels").equals(after.field("channels"))
                || !layout(before, channels).equals(layout(after, channels))) {
            return false;
        }
        Signal original = inspect(source, directory, before, isAac(before), timeout);
        Signal converted = inspect(candidate, directory, after, false, timeout);
        if (original == null || converted == null || original.samples() != converted.samples()) {
            return false;
        }
        BigDecimal tolerance = original.timeBase().max(converted.timeBase()).min(MAX_TICK);
        if (!close(original.start().subtract(sourceVideoStart), converted.start().subtract(candidateVideoStart), tolerance)
                || !close(original.end().subtract(sourceVideoStart), converted.end().subtract(candidateVideoStart), tolerance)) {
            return false;
        }
        if (isAac(before)) {
            requireNoClipping(source, directory, original, timeout);
        }
        return hash(source, directory, Optional.of(trim(original)), timeout)
                .equals(hash(candidate, directory, Optional.empty(), timeout));
    }

    static String layout(Row audio, int channels) {
        String layout = audio.field("channel_layout");
        if (!layout.isEmpty()) {
            return layout;
        }
        return switch (channels) {
            case 1 -> "mono";
            case 2 -> "stereo";
            default -> "";
        };
    }

    private static boolean validLayout(String layout, int channels) {
        return LAYOUTS.getOrDefault(layout, 0) == channels;
    }

    private static Optional<Row> firstTrack(Path source, Path directory, Duration timeout)
            throws IOException, InterruptedException {
        String report = MediaCommands.run(directory, probe(source, "-show_entries", "stream=" + STREAM_FIELDS), timeout);
        try (var rows = new ProbeRows(report, "stream")) {
            return Optional.ofNullable(rows.next());
        }
    }

    private static Signal inspect(Path source, Path directory, Row track, boolean trimAac, Duration timeout)
            throws IOException, InterruptedException {
        int rate = positive(track, "sample_rate");
        int channels = positive(track, "channels");
        String layout = layout(track, channels);
        BigDecimal base = timeBase(track);
        BigDecimal tolerance = base.min(MAX_TICK);
        boolean sampleClock = base.multiply(BigDecimal.valueOf(rate)).compareTo(ONE_SAMPLE_TICK) <= 0;
        Path report = Files.createTempFile(directory, "audio-frames-", ".xml");
        try {
            MediaCommands.runToFile(directory, probe(source, "-err_detect", "explode", "-show_entries", FRAME_FIELDS),
                    timeout, report);
            return readSignal(report, rate, channels, layout, base, tolerance, trimAac && sampleClock);
        } finally {
            Files.deleteIfExists(report);
        }
    }

    private static Signal readSignal(Path report, int rate, int channels, String expectedLayout, BigDecimal timeBase,
                                     BigDecimal tolerance, boolean sampleClockAac)
            throws IOException, InterruptedException {
        try (var rows = new ProbeRows(report, "frame")) {
            BigDecimal start = null;
            long total = 0;
            for (Row frame = rows.next(); frame != null; ) {
                Row next = rows.next();
                BigDecimal pts = timeBase.multiply(BigDecimal.valueOf(frame.number("pts")));
                if (start == null) {
                    start = pts;
                }
                long count = positive(frame, "nb_samples");
                if (channels != positive(frame, "channels") || !expectedLayout.equals(layout(frame, channels))
                        || !close(pts.subtract(start), seconds(total, rate), tolerance)) {
                    return null;
                }
                BigDecimal declared = reportedDuration(frame, timeBase);
                if (declared != null) {
                    if (sampleClockAac && next == null) {
                        // MP4 may mark the end inside the last AAC frame even when its decoder exposes padding.
                        long presented = declared.multiply(BigDecimal.valueOf(rate)).setScale(0, RoundingMode.HALF_UP)
                                .longValueExact();
                        if (presented <= 0 || presented > count
                                || !close(declared, seconds(presented, rate), seconds(1, rate))) {
                            return null;
                        }
                        count = presented;
                    } else if (!close(declared, seconds(count, rate), tolerance)) {
                        return null;
                    }
                }
                total = Math.addExact(total, count);
                frame = next;
            }
            return start == null || total <= 0 ? null
                    : new Signal(start, start.add(seconds(total, rate)), total, timeBase);
        } catch (ArithmeticException invalidLength) {
            throw new IOException("The audio sample sequence cannot be represented", invalidLength);
        }
    }

    private static BigDecimal reportedDuration(Row frame, BigDecimal timeBase) throws IOException {
        return frame.field("duration").isEmpty() && frame.field("pkt_duration").isEmpty() ? null
                : timeBase.multiply(BigDecimal.valueOf(frame.duration()));
    }

    private static List<String> probe(Path source, String... options) {
        var command = new ArrayList<>(List.of("ffprobe", "-v", "error", "-protocol_whitelist", "file",
                "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS, "-select_streams", "a:0"));
        Collections.addAll(command, options);
        Collections.addAll(command, "-of", "xml", "-i", source.toAbsolutePath().toString());
        return command;
    }

    private static List<String> decode(Path source) {
        return new ArrayList<>(List.of("ffmpeg", "-nostdin", "-hide_banner", "-v", "error", "-xerror",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-i", source.toAbsolutePath().toString(), "-map", "0:a:0"));
    }

    private static String hash(Path source, Path directory, Optional<String> filter, Duration timeout)
            throws IOException, InterruptedException {
        var command = decode(source);
        filter.ifPresent(value -> Collections.addAll(command, "-af", value));
        Collections.addAll(command, "-dither_method", "none", "-c:a", "pcm_s24le", "-f", "hash", "-hash", "SHA256", "-");
        String digest = MediaCommands.run(directory, command, timeout).strip();
        if (!digest.matches("SHA256=[0-9a-f]{64}")) {
            throw new IOException("FFmpeg did not report a valid audio digest");
        }
        return digest;
    }

    private static void requireNoClipping(Path source, Path directory, Signal signal, Duration timeout)
            throws IOException, InterruptedException {
        Path peaks = Files.createTempFile(directory, "audio-peaks-", ".txt");
        try {
            var command = decode(source);
            String filter = trim(signal) + ",astats=metadata=1:reset=0:measure_perchannel=none:measure_overall=Peak_level"
                    + ",ametadata=mode=print:key=lavfi.astats.Overall.Peak_level:file=" + peaks.getFileName();
            Collections.addAll(command, "-af", filter, "-f", "null", "-");
            MediaCommands.run(directory, command, timeout);
            boolean observed = false;
            try (var reader = Files.newBufferedReader(peaks)) {
                for (String line; (line = reader.readLine()) != null; ) {
                    if (Thread.interrupted()) {
                        throw new InterruptedException("Audio analysis cancelled");
                    }
                    if (line.startsWith(PEAK_KEY)) {
                        observed = true;
                        String value = line.substring(PEAK_KEY.length());
                        if (!"-inf".equals(value) && new BigDecimal(value).signum() > 0) {
                            throw new UnsupportedSourceException(Reason.AUDIO_CLIPPING,
                                    "AAC peaks above full scale would clip when converted to 24-bit audio.");
                        }
                    }
                }
                if (!observed) {
                    throw new IOException("FFmpeg did not report the decoded AAC peak level");
                }
            } catch (NumberFormatException nonfinitePeak) {
                throw new IOException("FFmpeg did not report a finite AAC peak level", nonfinitePeak);
            }
        } finally {
            Files.deleteIfExists(peaks);
        }
    }

    private static int positive(Row row, String name) throws IOException {
        long value = row.number(name);
        if (value <= 0 || value > Integer.MAX_VALUE) {
            throw new IOException("ffprobe did not report a valid audio " + name);
        }
        return (int) value;
    }

    private static BigDecimal timeBase(Row stream) throws IOException {
        String[] parts = stream.field("time_base").split("/", -1);
        try {
            if (parts.length != 2) {
                throw new NumberFormatException("Missing audio time base");
            }
            BigDecimal numerator = new BigDecimal(parts[0]);
            BigDecimal denominator = new BigDecimal(parts[1]);
            if (numerator.signum() <= 0 || denominator.signum() <= 0) {
                throw new NumberFormatException("Invalid audio time base");
            }
            return numerator.divide(denominator, MathContext.DECIMAL128);
        } catch (NumberFormatException failure) {
            throw new IOException("ffprobe did not report a valid audio time base", failure);
        }
    }

    private static BigDecimal seconds(long samples, int rate) {
        return BigDecimal.valueOf(samples).divide(BigDecimal.valueOf(rate), MathContext.DECIMAL128);
    }

    private static boolean close(BigDecimal first, BigDecimal second, BigDecimal tolerance) {
        return first.subtract(second).abs().compareTo(tolerance) <= 0;
    }

    private static String trim(Signal signal) {
        return "atrim=end_sample=" + signal.samples();
    }

    private static boolean isAac(Row audio) {
        return "aac".equals(audio.field("codec_name"));
    }

    private record Signal(BigDecimal start, BigDecimal end, long samples, BigDecimal timeBase) {
    }
}
