// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.inspection;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

/** Caractéristiques de la première piste vidéo et taille du fichier d'entrée. */
public record VideoInfo(
        String codec,
        int width,
        int height,
        String pixelFormat,
        Optional<Duration> duration,
        long fileSizeBytes,
        Optional<Details> details,
        String container) {
    public VideoInfo(String codec, int width, int height, String pixelFormat, Optional<Duration> duration,
                     long fileSizeBytes) {
        this(codec, width, height, pixelFormat, duration, fileSizeBytes, Optional.empty(), "");
    }

    public VideoInfo(String codec, int width, int height, String pixelFormat, Optional<Duration> duration,
                     long fileSizeBytes, Optional<Details> details) {
        this(codec, width, height, pixelFormat, duration, fileSizeBytes, details, "");
    }

    public VideoInfo withColorTransferConflict(Optional<ColorTransferConflict> conflict) {
        if (details.isEmpty() || details.orElseThrow().colorTransferConflict().equals(conflict)) {
            return this;
        }
        return new VideoInfo(codec, width, height, pixelFormat, duration, fileSizeBytes,
                details.map(value -> value.withColorTransferConflict(conflict)), container);
    }

    /** Properties reported by the container and decoder. They do not prove frame-by-frame compatibility. */
    public record Details(String profile, Optional<BigDecimal> averageFrameRate, String fieldOrder, String primaries,
                          String transfer, String matrix, String range, String pixelAspectRatio, DisplayData display,
                          List<Track> tracks, int chapterCount, Optional<ColorTransferConflict> colorTransferConflict) {
        public Details {
            tracks = List.copyOf(tracks);
            Objects.requireNonNull(colorTransferConflict);
        }

        public Details(String profile, Optional<BigDecimal> averageFrameRate, String fieldOrder, String primaries,
                       String transfer, String matrix, String range, String pixelAspectRatio, DisplayData display,
                       List<Track> tracks, int chapterCount) {
            this(profile, averageFrameRate, fieldOrder, primaries, transfer, matrix, range, pixelAspectRatio,
                    display, tracks, chapterCount, Optional.empty());
        }

        private Details withColorTransferConflict(Optional<ColorTransferConflict> conflict) {
            return new Details(profile, averageFrameRate, fieldOrder, primaries, transfer, matrix, range,
                    pixelAspectRatio, display, tracks, chapterCount, conflict);
        }
    }

    public record Track(OptionalInt index, String type, String codec, String tag, String profile,
                        OptionalInt channels, OptionalInt sampleRate, String channelLayout, OptionalInt bitsPerSample,
                        Optional<AdditionalVideo> additionalVideo, Optional<DisplayData> additionalDisplay,
                        StreamTiming timing) {
        public Track(OptionalInt index, String type, String codec, String tag, String profile, OptionalInt channels,
                     OptionalInt sampleRate, String channelLayout, OptionalInt bitsPerSample,
                     Optional<AdditionalVideo> additionalVideo, Optional<DisplayData> additionalDisplay) {
            this(index, type, codec, tag, profile, channels, sampleRate, channelLayout, bitsPerSample, additionalVideo,
                    additionalDisplay, StreamTiming.UNAVAILABLE);
        }
    }

    /** Timing declared for an individual stream, before any frame-by-frame verification. */
    public record StreamTiming(Optional<BigDecimal> nominalFrameRate, Optional<TimeBase> timeBase,
                               OptionalLong startPts, OptionalLong durationTs, OptionalLong frameCount) {
        private static final StreamTiming UNAVAILABLE = new StreamTiming(Optional.empty(), Optional.empty(),
                OptionalLong.empty(), OptionalLong.empty(), OptionalLong.empty());
    }

    public record TimeBase(int numerator, int denominator) {
    }

    /** Video properties for a stream other than the main one described above the track list. */
    public record AdditionalVideo(OptionalInt width, OptionalInt height, String pixelFormat, String pixelAspectRatio,
                                  String primaries, String transfer, String matrix, String range) {
    }

    public record DisplayData(List<String> types, OptionalInt rotation, List<Integer> matrix) {
        public DisplayData {
            types = List.copyOf(types);
            matrix = List.copyOf(matrix);
            if (!matrix.isEmpty() && matrix.size() != 9) {
                throw new IllegalArgumentException("A display matrix has nine coefficients.");
            }
        }
    }
}
