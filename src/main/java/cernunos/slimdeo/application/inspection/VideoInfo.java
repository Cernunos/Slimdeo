// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.inspection;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/** Caractéristiques de la première piste vidéo et taille du fichier d'entrée. */
public record VideoInfo(
        String codec,
        int width,
        int height,
        String pixelFormat,
        Optional<Duration> duration,
        long fileSizeBytes,
        Optional<Details> details) {
    public VideoInfo(String codec, int width, int height, String pixelFormat, Optional<Duration> duration,
                     long fileSizeBytes) {
        this(codec, width, height, pixelFormat, duration, fileSizeBytes, Optional.empty());
    }

    /** Properties reported by the container and decoder. They do not prove frame-by-frame compatibility. */
    public record Details(String profile, Optional<BigDecimal> averageFrameRate, String fieldOrder, String primaries,
                          String transfer, String matrix, String range, List<String> videoSideData,
                          OptionalInt displayRotation, List<Track> tracks, int chapterCount) {
        public Details {
            videoSideData = List.copyOf(videoSideData);
            tracks = List.copyOf(tracks);
        }
    }

    public record Track(String type, String codec, String tag, OptionalInt channels, OptionalInt sampleRate,
                        OptionalInt bitsPerSample) {
    }
}
