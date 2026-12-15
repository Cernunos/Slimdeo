// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.inspection;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.AVERAGE_FRAME_RATE;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.BITSTREAM_COLOR_TRANSFER;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.BITS_PER_SAMPLE;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.CHANNELS;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.CHANNEL_LAYOUT;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.CHAPTER_COUNT;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.CODEC;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.CODEC_TAG;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.COLOR_MATRIX;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.COLOR_PRIMARIES;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.COLOR_RANGE;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.COLOR_TRANSFER;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.CONTAINER;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.CONTAINER_COLOR_TRANSFER;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.DISPLAY_MATRIX;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.DISPLAY_ROTATION;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.DURATION_MS;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.DURATION_TS;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.FIELD_ORDER;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.FILE_SIZE_BYTES;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.FRAME_COUNT;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.HEIGHT;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.NOMINAL_FRAME_RATE;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.PIXEL_ASPECT_RATIO;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.PIXEL_FORMAT;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.PROFILE;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.SAMPLE_RATE;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.SIDE_DATA;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.START_PTS;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.STREAM_INDEX;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.TIME_BASE;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.TRACK_COUNT;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.TRACK_TYPE;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.WIDTH;

/** Technical media facts safe to share independently of the untrusted inspection report. */
public record MediaDiagnostic(Map<Field, String> video, List<Map<Field, String>> tracks) {
    public static final int MAX_TRACKS = 16;
    public static final int MAX_VALUE_LENGTH = 256;
    private static final long MAX_DIMENSION = 65_535;
    private static final long COORDINATE = 65_536;
    private static final long MAX_TIMELINE_TICKS = 1_000_000_000_000_000L;
    private static final String OTHER = "other";
    private static final Pattern INTEGER = Pattern.compile("-?[0-9]{1,19}");
    private static final Pattern ASPECT = Pattern.compile("[0-9]{1,5}:[0-9]{1,5}");
    private static final Pattern TIME_BASE_FORMAT = Pattern.compile("[0-9]{1,10}/[0-9]{1,10}");
    private static final Pattern RATE = Pattern.compile("[0-9]{1,5}(?:\\.[0-9]{1,6})?");
    private static final BigDecimal MAX_RATE = BigDecimal.valueOf(10_000);
    private static final UnaryOperator<String> SDR_TRANSFER = choices(ColorTransferConflict.Transfer.BT709.code(),
            ColorTransferConflict.Transfer.SRGB.code());
    private static final Map<String, String> SIDE_DATA_TYPES = Map.ofEntries(
            Map.entry("Display Matrix", "display_matrix"), Map.entry("Frame Cropping", "frame_cropping"),
            Map.entry("Mastering display metadata", "mastering_display"),
            Map.entry("Content light level metadata", "content_light_level"),
            Map.entry("DOVI configuration record", "dolby_vision"),
            Map.entry("Spherical Mapping", "spherical_mapping"), Map.entry("Stereo 3D", "stereo_3d"),
            Map.entry("ICC profile", "icc_profile"),
            Map.entry("Ambient viewing environment", "ambient_viewing_environment"));

    public enum Field {
        CONTAINER(MediaDiagnostic::container),
        CODEC(choices("av1", "h264", "hevc", "vp8", "vp9", "mpeg1video", "mpeg2video", "mpeg4", "mjpeg", "mpegh_3d_audio",
                "wmv1", "wmv2", "wmv3", "vc1", "prores", "dnxhd", "ffv1", "theora", "dvvideo", "rawvideo", "vvc",
                "aac", "ac3", "eac3", "alac", "flac", "opus", "mp2", "mp3", "vorbis", "wmav1", "wmav2", "wmapro",
                "dts", "truehd", "pcm_s8", "pcm_u8", "pcm_s16le", "pcm_s16be", "pcm_s24le", "pcm_s24be", "pcm_s32le",
                "pcm_s32be", "pcm_f32le", "pcm_f32be", "pcm_f64le", "pcm_f64be", "pcm_alaw", "pcm_mulaw", "mov_text",
                "subrip", "ass", "ssa", "webvtt", "dvd_subtitle", "hdmv_pgs_subtitle", "bin_data", "tmcd")),
        CODEC_TAG(choices("avc1", "avc3", "av01", "hvc1", "hev1", "dvh1", "dvhe", "mp4v", "mp4a", "vp08", "vp09",
                "mebx", "mett", "mdta", "rtmd", "tmcd", "tx3g", "text", "stpp", "sowt", "twos", "lpcm", "ac-3",
                "ec-3", "apch", "apcn", "apcs", "apco", "ap4h", "ap4x", "alac", "Opus", "fLaC")),
        PROFILE(choices("Baseline", "Constrained Baseline", "Main", "Extended", "High", "High 10", "High 10 Intra",
                "High 4:2:2", "High 4:2:2 Intra", "High 4:4:4 Predictive", "High 4:4:4 Intra", "Main 10",
                "Main Still Picture", "Rext", "Professional", "LC", "HE-AAC", "HE-AACv2", "LD", "ELD", "SSR", "LTP",
                "Simple Profile", "Advanced Simple Profile", "Profile 0", "Profile 1", "Profile 2", "Profile 3")),
        WIDTH(wholeNumber(1, MAX_DIMENSION)),
        HEIGHT(wholeNumber(1, MAX_DIMENSION)),
        PIXEL_FORMAT(choices("yuv420p", "yuvj420p", "yuv422p", "yuvj422p", "yuv444p", "yuvj444p",
                "yuv420p10le", "yuv420p10be", "yuv422p10le", "yuv422p10be", "yuv444p10le", "yuv444p10be",
                "yuv420p12le", "yuv422p12le", "yuv444p12le", "yuv444p16le", "yuva420p", "yuva444p10le",
                "nv12", "p010le", "rgb24", "bgr24", "rgba", "bgra", "gbrp", "gbrp10le", "gbrp12le", "gray", "gray10le")),
        PIXEL_ASPECT_RATIO(MediaDiagnostic::aspectRatio),
        AVERAGE_FRAME_RATE(MediaDiagnostic::frameRate),
        FIELD_ORDER(choices("progressive", "tt", "bb", "tb", "bt")),
        COLOR_PRIMARIES(choices("bt709", "bt470m", "bt470bg", "smpte170m", "smpte240m", "film", "bt2020",
                "smpte428", "smpte431", "smpte432", "jedec-p22", "ebu3213")),
        COLOR_TRANSFER(choices("bt709", "gamma22", "gamma28", "smpte170m", "smpte240m", "linear", "log", "log_sqrt",
                "log100", "log316", "iec61966-2-4", "bt1361e", "iec61966-2-1", "bt2020-10", "bt2020-12",
                "smpte2084", "smpte428", "arib-std-b67")),
        CONTAINER_COLOR_TRANSFER(SDR_TRANSFER),
        BITSTREAM_COLOR_TRANSFER(SDR_TRANSFER),
        COLOR_MATRIX(choices("gbr", "bt709", "fcc", "bt470bg", "smpte170m", "smpte240m", "ycgco", "bt2020nc", "bt2020c",
                "smpte2085", "chroma-derived-nc", "chroma-derived-c", "ictcp", "ipt-c2", "ycgco-re", "ycgco-ro")),
        COLOR_RANGE(choices("tv", "pc")),
        DURATION_MS(wholeNumber(0, Long.MAX_VALUE)),
        FILE_SIZE_BYTES(wholeNumber(0, Long.MAX_VALUE)),
        CHAPTER_COUNT(wholeNumber(0, 65_535)),
        TRACK_COUNT(wholeNumber(0, 65_535)),
        DISPLAY_ROTATION(wholeNumber(-180, 180)),
        DISPLAY_MATRIX(value -> value),
        SIDE_DATA(MediaDiagnostic::knownSideData),
        STREAM_INDEX(wholeNumber(0, 65_535)),
        TRACK_TYPE(choices("video", "audio", "data", "subtitle", "attachment", OTHER)),
        NOMINAL_FRAME_RATE(MediaDiagnostic::frameRate),
        TIME_BASE(MediaDiagnostic::timeBase),
        START_PTS(wholeNumber(-MAX_TIMELINE_TICKS, MAX_TIMELINE_TICKS)),
        DURATION_TS(wholeNumber(0, MAX_TIMELINE_TICKS)),
        FRAME_COUNT(wholeNumber(0, 1_000_000_000_000L)),
        CHANNELS(wholeNumber(1, 128)),
        SAMPLE_RATE(wholeNumber(1, 768_000)),
        CHANNEL_LAYOUT(choices("mono", "stereo", "2.1", "3.0", "3.0(back)", "4.0", "quad", "quad(side)", "4.1",
                "5.0", "5.0(side)", "5.1", "5.1(side)", "6.0", "6.0(front)", "hexagonal", "6.1", "6.1(back)",
                "6.1(front)", "7.0", "7.0(front)", "7.1", "7.1(wide)", "7.1(wide-side)", "octagonal", "downmix",
                "5.1.2", "5.1.4", "7.1.2", "7.1.4")),
        BITS_PER_SAMPLE(wholeNumber(1, 64));

        private final UnaryOperator<String> canonical;

        Field(UnaryOperator<String> canonical) {
            this.canonical = canonical;
        }
    }

    public MediaDiagnostic {
        video = checked(video, Scopes.VIDEO);
        tracks = tracks.stream().limit(MAX_TRACKS).map(track -> checked(track, Scopes.TRACK)).toList();
    }

    private static final class Scopes {
        private static final Set<Field> VIDEO = Set.of(CONTAINER, CODEC, PROFILE, WIDTH, HEIGHT, PIXEL_FORMAT,
                PIXEL_ASPECT_RATIO, AVERAGE_FRAME_RATE, FIELD_ORDER, COLOR_PRIMARIES, COLOR_TRANSFER, COLOR_MATRIX,
                COLOR_RANGE, CONTAINER_COLOR_TRANSFER, BITSTREAM_COLOR_TRANSFER, DURATION_MS, FILE_SIZE_BYTES,
                CHAPTER_COUNT, TRACK_COUNT, DISPLAY_ROTATION, DISPLAY_MATRIX, SIDE_DATA);
        private static final Set<Field> TRACK = Set.of(STREAM_INDEX, TRACK_TYPE, CODEC, CODEC_TAG, PROFILE,
                WIDTH, HEIGHT, PIXEL_FORMAT, PIXEL_ASPECT_RATIO, COLOR_PRIMARIES, COLOR_TRANSFER, COLOR_MATRIX, COLOR_RANGE,
                DISPLAY_ROTATION, DISPLAY_MATRIX, SIDE_DATA, CHANNELS, SAMPLE_RATE, CHANNEL_LAYOUT, BITS_PER_SAMPLE,
                NOMINAL_FRAME_RATE, TIME_BASE, START_PTS, DURATION_TS, FRAME_COUNT);
    }

    public static MediaDiagnostic from(VideoInfo info) {
        var video = new EnumMap<Field, String>(Field.class);
        video.put(CONTAINER, info.container());
        video.put(CODEC, info.codec());
        video.put(WIDTH, Integer.toString(info.width()));
        video.put(HEIGHT, Integer.toString(info.height()));
        video.put(PIXEL_FORMAT, info.pixelFormat());
        info.duration().filter(duration -> duration.compareTo(Duration.ofMillis(Long.MAX_VALUE)) <= 0)
                .filter(duration -> !duration.isNegative())
                .ifPresent(duration -> video.put(DURATION_MS, Long.toString(duration.toMillis())));
        video.put(FILE_SIZE_BYTES, Long.toString(info.fileSizeBytes()));
        var tracks = new ArrayList<Map<Field, String>>();
        info.details().ifPresent(details -> describe(details, video, tracks));
        return new MediaDiagnostic(video, tracks);
    }

    private static void describe(VideoInfo.Details details, Map<Field, String> video, List<Map<Field, String>> tracks) {
        video.put(PROFILE, details.profile());
        details.averageFrameRate().ifPresent(rate -> video.put(AVERAGE_FRAME_RATE, roundedFrameRate(rate)));
        video.put(FIELD_ORDER, details.fieldOrder());
        video.put(PIXEL_ASPECT_RATIO, details.pixelAspectRatio());
        color(video, details.primaries(), details.transfer(), details.matrix(), details.range());
        details.colorTransferConflict().ifPresent(conflict -> {
            video.put(CONTAINER_COLOR_TRANSFER, conflict.container().code());
            video.put(BITSTREAM_COLOR_TRANSFER, conflict.bitstream().code());
        });
        display(video, details.display());
        video.put(CHAPTER_COUNT, Integer.toString(details.chapterCount()));
        video.put(TRACK_COUNT, Integer.toString(details.tracks().size()));
        details.tracks().stream().limit(MAX_TRACKS).map(MediaDiagnostic::describeTrack).forEach(tracks::add);
    }

    private static Map<Field, String> describeTrack(VideoInfo.Track track) {
        var fields = new EnumMap<Field, String>(Field.class);
        putInt(fields, STREAM_INDEX, track.index());
        fields.put(TRACK_TYPE, track.type());
        fields.put(CODEC, track.codec());
        fields.put(CODEC_TAG, track.tag());
        fields.put(PROFILE, track.profile());
        putInt(fields, CHANNELS, track.channels());
        putInt(fields, SAMPLE_RATE, track.sampleRate());
        fields.put(CHANNEL_LAYOUT, track.channelLayout());
        putInt(fields, BITS_PER_SAMPLE, track.bitsPerSample());
        track.additionalVideo().ifPresent(video -> {
            putInt(fields, WIDTH, video.width());
            putInt(fields, HEIGHT, video.height());
            fields.put(PIXEL_FORMAT, video.pixelFormat());
            fields.put(PIXEL_ASPECT_RATIO, video.pixelAspectRatio());
            color(fields, video.primaries(), video.transfer(), video.matrix(), video.range());
        });
        track.additionalDisplay().ifPresent(data -> display(fields, data));
        timing(fields, track.timing());
        return fields;
    }

    private static void timing(Map<Field, String> fields, VideoInfo.StreamTiming timing) {
        timing.nominalFrameRate().ifPresent(rate -> fields.put(NOMINAL_FRAME_RATE, roundedFrameRate(rate)));
        timing.timeBase().ifPresent(clock -> fields.put(TIME_BASE, clock.numerator() + "/" + clock.denominator()));
        putLong(fields, START_PTS, timing.startPts());
        putLong(fields, DURATION_TS, timing.durationTs());
        putLong(fields, FRAME_COUNT, timing.frameCount());
    }

    private static void color(Map<Field, String> fields, String primaries, String transfer, String matrix, String range) {
        fields.put(COLOR_PRIMARIES, primaries);
        fields.put(COLOR_TRANSFER, transfer);
        fields.put(COLOR_MATRIX, matrix);
        fields.put(COLOR_RANGE, range);
    }

    private static void display(Map<Field, String> fields, VideoInfo.DisplayData display) {
        putInt(fields, DISPLAY_ROTATION, display.rotation());
        if (!display.matrix().isEmpty()) {
            String coefficients = String.join(",", display.matrix().stream().map(String::valueOf).toList());
            String known = matrix(coefficients, fields);
            fields.put(DISPLAY_MATRIX, known == null ? OTHER : known);
        }
        if (!display.types().isEmpty()) {
            fields.put(SIDE_DATA, String.join(",", display.types().stream()
                    .map(type -> SIDE_DATA_TYPES.getOrDefault(type, OTHER)).distinct().sorted().toList()));
        }
    }

    private static void putInt(Map<Field, String> fields, Field field, OptionalInt value) {
        value.ifPresent(number -> fields.put(field, Integer.toString(number)));
    }

    private static void putLong(Map<Field, String> fields, Field field, OptionalLong value) {
        value.ifPresent(number -> fields.put(field, Long.toString(number)));
    }

    private static Map<Field, String> checked(Map<Field, String> input, Set<Field> scope) {
        var fields = new EnumMap<Field, String>(Field.class);
        for (var entry : input.entrySet()) {
            if (entry.getKey() == null || !scope.contains(entry.getKey()) || entry.getValue() == null
                    || entry.getValue().length() > MAX_VALUE_LENGTH) {
                continue;
            }
            String valid = entry.getKey().canonical.apply(entry.getValue());
            if (valid != null) {
                fields.put(entry.getKey(), valid);
            }
        }
        fields.computeIfPresent(DISPLAY_MATRIX, (field, value) -> matrix(value, fields));
        return Collections.unmodifiableMap(fields);
    }

    private static UnaryOperator<String> choices(String... choices) {
        var valid = Set.of(choices);
        return value -> valid.contains(value) ? value : null;
    }

    private static UnaryOperator<String> wholeNumber(long min, long max) {
        return value -> integer(value, min, max);
    }

    private static String integer(String value, long min, long max) {
        if (!INTEGER.matcher(value).matches()) {
            return null;
        }
        try {
            long number = Long.parseLong(value);
            return number >= min && number <= max ? Long.toString(number) : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static String container(String value) {
        return switch (value) {
            case "mov,mp4,m4a,3gp,3g2,mj2", "mov", "mp4", "3gp", "iso-bmff" -> "iso-bmff";
            case "matroska,webm", "matroska", "webm", "matroska-webm" -> "matroska-webm";
            case "avi", "asf", "mpeg", "mpegts", "flv", "ogg", "nut", "mxf" -> value;
            default -> null;
        };
    }

    private static String aspectRatio(String value) {
        if (!ASPECT.matcher(value).matches()) {
            return null;
        }
        String[] parts = value.split(":");
        String numerator = integer(parts[0], 0, MAX_DIMENSION);
        String denominator = integer(parts[1], 1, MAX_DIMENSION);
        if (numerator == null || denominator == null || ("0".equals(numerator) && !"1".equals(denominator))) {
            return null;
        }
        return numerator + ":" + denominator;
    }

    private static String frameRate(String value) {
        return RATE.matcher(value).matches() ? roundedFrameRate(new BigDecimal(value)) : null;
    }

    private static String timeBase(String value) {
        if (!TIME_BASE_FORMAT.matcher(value).matches()) {
            return null;
        }
        String[] parts = value.split("/");
        String numerator = integer(parts[0], 1, Integer.MAX_VALUE);
        String denominator = integer(parts[1], 1, Integer.MAX_VALUE);
        return numerator == null || denominator == null ? null : numerator + "/" + denominator;
    }

    private static String roundedFrameRate(BigDecimal value) {
        if (value.scale() > 100 || value.precision() > 100 || value.signum() <= 0 || value.compareTo(MAX_RATE) > 0) {
            return null;
        }
        var rounded = value.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
        return rounded.signum() > 0 ? rounded.toPlainString() : null;
    }

    private static String knownSideData(String values) {
        var recognized = List.of(values.split(",")).stream()
                .filter(type -> OTHER.equals(type) || SIDE_DATA_TYPES.containsValue(type)).distinct().sorted().toList();
        return recognized.isEmpty() ? null : String.join(",", recognized);
    }

    /** Retain only standard orthogonal coefficients, with no arbitrary translation payload. */
    private static String matrix(String value, Map<Field, String> fields) {
        if (OTHER.equals(value)) {
            return value;
        }
        String angle = fields.getOrDefault(DISPLAY_ROTATION, "");
        long width = fixedPointDimension(fields.get(WIDTH));
        long height = fixedPointDimension(fields.get(HEIGHT));
        var standard = switch (angle) {
            case "90" -> List.of("0,-65536,0,65536,0,0,0,0,1073741824",
                    "0,-65536,0,65536,0,0,0," + width + ",1073741824");
            case "-90" -> List.of("0,65536,0,-65536,0,0,0,0,1073741824",
                    "0,65536,0,-65536,0,0," + height + ",0,1073741824");
            case "180", "-180" -> List.of("-65536,0,0,0,-65536,0,0,0,1073741824",
                    "-65536,0,0,0,-65536,0," + width + "," + height + ",1073741824");
            case "0" -> List.of("65536,0,0,0,65536,0,0,0,1073741824");
            default -> List.<String>of();
        };
        return standard.contains(value) ? value : null;
    }

    private static long fixedPointDimension(String value) {
        String valid = value == null ? null : integer(value, 1, Integer.MAX_VALUE / COORDINATE);
        return valid == null ? 0 : COORDINATE * Long.parseLong(valid);
    }
}
