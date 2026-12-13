// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.DetectedTrack;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.Tracks;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Supplies a checked native text subtitle input to the Matroska muxer. */
public final class FfmpegTextSubtitles {
    private FfmpegTextSubtitles() { }

    public static boolean isTx3g(Map<String, String> track) {
        return "subtitle".equals(track.get("codec_type")) && "mov_text".equals(track.get("codec_name"))
                && "tx3g".equals(track.get("codec_tag_string"));
    }

    public static boolean supportsSourceProfile(Map<String, String> video, Map<String, String> audio) {
        return "h264".equals(video.get("codec_name")) && "avc1".equals(video.get("codec_tag_string"))
                && "yuv420p".equals(FfmpegPictureFormat.normalizedPixels(video.getOrDefault("pix_fmt", "")))
                && "aac".equals(audio.get("codec_name")) && "LC".equals(audio.get("profile"))
                && "2".equals(audio.get("channels")) && "48000".equals(audio.get("sample_rate"));
    }

    static Optional<Tx3gTextMetadata.Track> inspect(Path source, Path directory, Tracks tracks, VideoTreatment treatment)
            throws IOException, InterruptedException {
        if (tracks.subtitle().isEmpty()) {
            return Optional.empty();
        }
        if (!tracks.mp4() || !tracks.camera().tracks().isEmpty() || treatment.lut().isPresent()
                || !supportsSourceProfile(tracks.video().fields(), tracks.audio().map(Row::fields).orElse(Map.of()))) {
            throw ineligible("The timed text profile requires one tx3g track, H.264 avc1 4:2:0 and stereo AAC LC at 48 kHz.");
        }
        var subtitles = Tx3gTextMetadata.read(source, directory, tracks.subtitle().orElseThrow());
        subtitles.requireSubRipTimebase(containerStart(tracks.containerStart()));
        return Optional.of(subtitles);
    }

    static void checkVideoClock(Tracks tracks, Row firstFrame) throws UnsupportedSourceException {
        FfmpegCameraTracks.checkVideoClock(tracks.camera(), tracks.video(), firstFrame);
        if (tracks.subtitle().isPresent() && !tracks.video().field("start_pts").equals(firstFrame.field("pts"))) {
            throw ineligible("The declared MP4 video start does not match the first decoded image.");
        }
    }

    static void requireWithin(Optional<Tx3gTextMetadata.Track> subtitles, BigDecimal videoStart, Duration duration)
            throws UnsupportedSourceException {
        if (subtitles.isPresent()) {
            subtitles.orElseThrow().requireWithin(videoStart, duration);
        }
    }

    static boolean matches(Optional<Tx3gTextMetadata.Track> original, Path candidate, Path directory,
                           Optional<Row> converted, BigDecimal sourceVideoStart, BigDecimal outputVideoStart)
            throws IOException, InterruptedException {
        if (original.isEmpty() || converted.isEmpty()) {
            return original.isEmpty() && converted.isEmpty();
        }
        return original.orElseThrow().matches(candidate, directory, converted.orElseThrow(), sourceVideoStart, outputVideoStart);
    }

    static Prepared prepare(Path source, Path directory) throws IOException, InterruptedException {
        String metadata = MediaCommands.run(directory, FfmpegTrackLayout.probe(source, "-select_streams", "s", "-show_entries",
                "stream=index,id,codec_type,codec_name,codec_tag_string,time_base,nb_frames:stream_disposition:stream_tags:format=start_time"),
                Duration.ofMinutes(2));
        String start = "";
        Row subtitle = null;
        try (var rows = new ProbeRows(metadata, "stream", "format")) {
            for (Row row; (row = rows.next()) != null; ) {
                if ("format".equals(row.name())) {
                    start = row.field("start_time");
                } else if (subtitle != null || !isTx3g(row.fields())) {
                    throw ineligible("The MP4 timed text input must have one qualified tx3g track.");
                } else {
                    subtitle = row;
                }
            }
        }
        if (subtitle == null) {
            return Prepared.NONE;
        }
        var track = Tx3gTextMetadata.read(source, directory, subtitle);
        Path subtitles = Files.createTempFile(directory, "subtitles-", ".srt");
        try {
            track.writeSubRip(subtitles, containerStart(start));
            return new Prepared(Optional.of(subtitles), track.language(), track.disposition());
        } catch (IOException | InterruptedException | RuntimeException failure) {
            try {
                Files.deleteIfExists(subtitles);
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    private static BigDecimal containerStart(String start) throws UnsupportedSourceException {
        try {
            return new BigDecimal(start);
        } catch (NumberFormatException unavailable) {
            throw ineligible("The MP4 container start does not provide a subtitle timeline reference.");
        }
    }

    static UnsupportedSourceException ineligible(String explanation) {
        return UnsupportedSourceException.forAdditionalTrack(new DetectedTrack("subtitle", "mov_text", "tx3g"), explanation);
    }

    record Prepared(Optional<Path> input, String language, String disposition) implements AutoCloseable {
        static final Prepared NONE = new Prepared(Optional.empty(), "", "");

        void addInputOptions(List<String> command) {
            input.ifPresent(path -> command.addAll(List.of("-protocol_whitelist", "file", "-f", "srt", "-i", path.toString())));
        }

        void addOutputOptions(List<String> command) {
            if (input.isPresent()) {
                command.addAll(List.of("-map", "1:s:0", "-c:s", "copy", "-metadata:s:s:0", "language=" + language,
                        "-disposition:s:0", disposition));
            }
        }

        @Override
        public void close() throws IOException {
            if (input.isPresent()) {
                Files.deleteIfExists(input.orElseThrow());
            }
        }
    }
}
