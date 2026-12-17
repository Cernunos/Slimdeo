// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** FFmpeg's representation of the sample layout and color properties needed by its filters and encoders. */
public record FfmpegPictureFormat(String pixels, String range, String chromaLocation, int width, int height) {
    private static final String FULL_RANGE_ALIAS = "yuvj420p";
    private static final String TEN_BIT_PIXELS = "yuv420p10le";
    private static final String TEN_BIT_422_PIXELS = "yuv422p10le";
    private static final long UHD_PIXELS = 3840L * 2160;
    private static final Set<String> SUPPORTED_PIXELS = Set.of("yuv420p", FULL_RANGE_ALIAS, TEN_BIT_PIXELS,
            TEN_BIT_422_PIXELS);
    private static final Set<String> CHROMA_LOCATIONS = Set.of("left", "center", "topleft", "top", "bottomleft", "bottom");

    static FfmpegPictureFormat read(Path source, Path directory) throws IOException, InterruptedException {
        return readSource(source, directory).picture();
    }

    static Source readSource(Path source, Path directory) throws IOException, InterruptedException {
        return readSource(source, directory, Duration.ofMinutes(2));
    }

    static Source readSource(Path source, Path directory, Duration timeout) throws IOException, InterruptedException {
        String metadata = MediaCommands.run(directory, List.of(
                "ffprobe", "-v", "error", "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-select_streams", "V:0", "-show_entries", "stream=codec_name,codec_tag_string,profile,time_base,"
                        + FfmpegTrackLayout.PICTURE_FIELDS + ":format=format_name"
                        + ":stream_side_data=" + QuickTimeDisplay.SIDE_DATA_FIELDS,
                "-of", "xml", "-i", source.toAbsolutePath().toString()), timeout);
        try (var rows = new ProbeRows(metadata, "stream", "format")) {
            Row video = null;
            String container = "";
            for (Row row; (row = rows.next()) != null; ) {
                if ("stream".equals(row.name())) {
                    video = row;
                } else {
                    container = row.field("format_name");
                }
            }
            if (video == null) {
                throw new UnsupportedSourceException(Reason.NO_VIDEO, "The input has no video track.");
            }
            return new Source(from(video).requireSupported(), container, video);
        }
    }

    record Source(FfmpegPictureFormat picture, String container, Row video) {
        boolean canCarryPixelTimedVideo() {
            String codec = video.field("codec_name");
            return container.contains("mp4") && (TimedMetadataProfile.hasLimitedSrgbPixelColor(video.fields())
                    || ("pc".equals(picture.declaredRange()) && ("hevc".equals(codec) || "h264".equals(codec))));
        }

        boolean usesDemuxerClock() {
            // ASF audio can place the first video frame between two ticks of the nominal video cadence.
            return "asf".equals(container);
        }
    }

    static FfmpegPictureFormat from(Row video) throws IOException {
        return new FfmpegPictureFormat(video.field("pix_fmt"), video.field("color_range"), video.field("chroma_location"),
                Math.toIntExact(video.number("width")), Math.toIntExact(video.number("height")));
    }

    public static boolean supportsPixelFormat(String pixels) {
        return SUPPORTED_PIXELS.contains(pixels);
    }

    FfmpegPictureFormat requireSupported() throws UnsupportedSourceException {
        if (!supportsPixelFormat(pixels)) {
            throw UnsupportedSourceException.forPixelFormat(pixels);
        }
        if (usesFullRangeAlias() && !"pc".equals(declaredRange())) {
            throw new UnsupportedSourceException(Reason.VIDEO_FORMAT_CHANGES,
                    "The input pixel format and color range are inconsistent.");
        }
        return this;
    }

    String normalizedPixels() {
        return normalizedPixels(pixels);
    }

    static String normalizedPixels(String pixels) {
        return FULL_RANGE_ALIAS.equals(pixels) ? "yuv420p" : pixels;
    }

    static String effectiveRange(String pixels, String range, boolean implicitLimitedRange) {
        if (!range.isEmpty() && !"unknown".equals(range)) {
            return range;
        }
        if (FULL_RANGE_ALIAS.equals(pixels)) {
            // The deprecated JPEG alias already encodes the full-range interpretation.
            return "pc";
        }
        return implicitLimitedRange ? "tv" : range;
    }

    private String declaredRange() {
        return effectiveRange(pixels, range, false);
    }

    private boolean usesFullRangeAlias() {
        return FULL_RANGE_ALIAS.equals(pixels);
    }

    String normalizationFilter() {
        if (!usesFullRangeAlias()) {
            return "";
        }
        // Keep the sample values and any known chroma position while replacing the deprecated format name.
        String chroma = CHROMA_LOCATIONS.contains(chromaLocation)
                ? ":in_chroma_loc=" + chromaLocation + ":out_chroma_loc=" + chromaLocation : "";
        return "scale=in_range=pc:out_range=pc" + chroma + ",format=yuv420p";
    }

    FfmpegPictureFormat normalized() {
        return new FfmpegPictureFormat(normalizedPixels(), declaredRange(), chromaLocation, width, height);
    }

    FfmpegPictureFormat rendered() {
        return new FfmpegPictureFormat(normalizedPixels(), "tv", chromaLocation, width, height);
    }

    boolean isUhdOrLarger() {
        return (long) width * height >= UHD_PIXELS;
    }

    boolean isTenBit422() {
        return TEN_BIT_422_PIXELS.equals(pixels);
    }

    boolean isUhd422() {
        return isTenBit422() && isUhdOrLarger();
    }

    int encodingParallelism() {
        if (isUhd422()) {
            // A 4:2:2 frame stores twice as many chroma samples as a 4:2:0 frame.
            return 1;
        }
        return isUhdOrLarger() && TEN_BIT_PIXELS.equals(pixels) ? 2 : 4;
    }

    void addOutputOptions(List<String> command, String filter) {
        if (!filter.isEmpty()) {
            command.addAll(List.of("-vf", filter));
        }
        // The '+' makes FFmpeg fail if the encoder cannot use this format without another conversion.
        command.addAll(List.of("-pix_fmt", "+" + normalizedPixels()));
        String declaredRange = declaredRange();
        if ("pc".equals(declaredRange) || "tv".equals(declaredRange)) {
            command.addAll(List.of("-color_range", declaredRange));
        }
        if (CHROMA_LOCATIONS.contains(chromaLocation)) {
            command.addAll(List.of("-chroma_sample_location", chromaLocation));
        }
    }
}
