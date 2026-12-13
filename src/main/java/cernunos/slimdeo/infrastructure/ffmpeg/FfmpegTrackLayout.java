// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.DetectedTrack;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.media.LegacyVideoProfile;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Reads the stream layout shared by source inspection and candidate verification. */
final class FfmpegTrackLayout {
    static final String PICTURE_FIELDS = "width,height,pix_fmt,sample_aspect_ratio,"
            + "color_range,color_space,color_transfer,color_primaries,chroma_location";
    private static final String STREAM_FIELDS = "stream=index,id,codec_type,codec_name,codec_tag_string,time_base,r_frame_rate,field_order,"
            + "start_pts,duration_ts,nb_frames,profile,sample_rate,channels,channel_layout,bits_per_raw_sample,extradata_hash,"
            + PICTURE_FIELDS
            + ":stream_disposition:stream_tags:stream_side_data=" + QuickTimeDisplay.SIDE_DATA_FIELDS
            + ":chapter=id:format=format_name,start_time:format_tags";

    private FfmpegTrackLayout() { }

    record Tracks(Row video, Optional<Row> audio, Optional<Row> subtitle, boolean matroska, boolean mp4,
                  Optional<LegacyVideoProfile> legacyProfile, String containerStart,
                  FfmpegCameraTracks.Metadata camera, List<Row> attachments) {
        boolean matchesCandidateLayout(Tracks candidate, VideoTreatment treatment) {
            return "av1".equals(candidate.video.field("codec_name")) && candidate.matroska
                    && video.disposition().equals(candidate.video.disposition())
                    && audio.isPresent() == candidate.audio.isPresent()
                    && camera.matchesRenderingTags(candidate.camera, treatment.lut().isPresent())
                    && treatment.lut().map(VideoTreatment.Lut::sha256)
                            .equals(FfmpegCameraTracks.tag(candidate.video, "slimdeo_lut_sha256"));
        }
    }

    static Tracks read(Path input, Path directory, boolean output) throws IOException, InterruptedException {
        var report = readReport(input, directory);
        var streams = report.streams();
        Row video = unique(streams.stream().filter(FfmpegTrackLayout::isVideo).toList(), Reason.MULTIPLE_VIDEO_TRACKS,
                "The file has more than one video track.")
                .orElseThrow(() -> new UnsupportedSourceException(Reason.NO_VIDEO, "The file has no video track."));
        var audio = unique(byType(streams, "audio"), Reason.MULTIPLE_AUDIO_TRACKS, "The file has more than one audio track.");
        var subtitles = byType(streams, "subtitle");
        var subtitle = readSubtitle(subtitles, output);
        var other = otherTracks(streams, subtitles, output);
        var container = report.container();
        String containerName = container == null ? "" : container.field("format_name");
        var legacyProfile = LegacyVideoProfile.forContainer(containerName);
        if (!output && legacyProfile.isPresent() && !legacyProfile.orElseThrow().matches(video.field("codec_name"),
                video.field("pix_fmt"), audio.map(track -> track.field("codec_name")))) {
            throw new UnsupportedSourceException("The video codec, picture format or audio track is outside the "
                    + "qualified archive profile for this container.");
        }
        var camera = output ? FfmpegCameraTracks.metadata(video, container, other.camera())
                : FfmpegCameraTracks.sourceMetadata(input, video, container, other.camera(), audio);
        String containerStart = container == null ? "" : container.field("start_time");
        boolean mp4 = containerName.contains("mp4") && FfmpegCameraTracks.tag(container, "major_brand")
                .filter(brand -> !brand.equals("qt  ")).isPresent();
        return new Tracks(video, audio, subtitle, containerName.startsWith("matroska"), mp4, legacyProfile,
                containerStart, camera, other.attachments());
    }

    private static Report readReport(Path input, Path directory) throws IOException, InterruptedException {
        try {
            String metadata = MediaCommands.run(directory,
                    probe(input, "-show_data_hash", "SHA256", "-show_entries", STREAM_FIELDS), Duration.ofMinutes(2));
            Row container = null;
            var streams = new ArrayList<Row>();
            try (var rows = new ProbeRows(metadata, "stream", "chapter", "format")) {
                for (Row row; (row = rows.next()) != null; ) {
                    switch (row.name()) {
                        case "format" -> container = row;
                        case "chapter" -> throw new UnsupportedSourceException(Reason.CHAPTERS,
                                "The file contains chapters outside the qualified profile.");
                        default -> streams.add(row);
                    }
                }
            }
            return new Report(streams, container);
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.MEDIA_TRACKS, failure);
        }
    }

    private static Optional<Row> readSubtitle(List<Row> subtitles, boolean output) throws UnsupportedSourceException {
        if (subtitles.isEmpty()) {
            return Optional.empty();
        }
        var first = subtitles.getFirst();
        boolean recognized = output ? "subrip".equals(first.field("codec_name"))
                : FfmpegTextSubtitles.isTx3g(first.fields());
        if (subtitles.size() != 1 || !recognized) {
            throw unsupportedTrack(first);
        }
        return Optional.of(first);
    }

    private static OtherTracks otherTracks(List<Row> streams, List<Row> subtitles, boolean output)
            throws UnsupportedSourceException {
        var camera = new ArrayList<Row>();
        var attachments = new ArrayList<Row>();
        for (Row row : streams) {
            if (isVideo(row) || "audio".equals(row.field("codec_type")) || subtitles.contains(row)) {
                continue;
            }
            if (output && FfmpegCameraTracks.knownAttachment(row)) {
                attachments.add(row);
            } else if (!output && FfmpegCameraTracks.supportedTrack(row)) {
                camera.add(row);
            } else {
                throw unsupportedTrack(row);
            }
        }
        return new OtherTracks(List.copyOf(camera), List.copyOf(attachments));
    }

    private static Optional<Row> unique(List<Row> rows, Reason reason, String message) throws UnsupportedSourceException {
        if (rows.size() > 1) {
            throw new UnsupportedSourceException(reason, message);
        }
        return rows.stream().findFirst();
    }

    private static List<Row> byType(List<Row> rows, String type) {
        return rows.stream().filter(row -> type.equals(row.field("codec_type"))).toList();
    }

    private static boolean isVideo(Row row) {
        return "video".equals(row.field("codec_type")) && !"1".equals(row.disposition().get("attached_pic"));
    }

    private static UnsupportedSourceException unsupportedTrack(Row row) {
        return switch (row.field("codec_tag_string")) {
            case "tmcd" -> new UnsupportedSourceException(Reason.TIMECODE_TRACK, "The file has a dedicated timecode track.");
            case "rtmd" -> new UnsupportedSourceException(Reason.CAMERA_METADATA_TRACK, "The file has dedicated camera metadata.");
            default -> UnsupportedSourceException.forAdditionalTrack(
                    new DetectedTrack(row.field("codec_type"), row.field("codec_name"), row.field("codec_tag_string")));
        };
    }

    static List<String> probe(Path input, String... options) {
        var command = new ArrayList<>(List.of("ffprobe", "-v", "error", "-protocol_whitelist", "file",
                "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS));
        Collections.addAll(command, options);
        Collections.addAll(command, "-of", "xml", "-i", input.toAbsolutePath().toString());
        return command;
    }

    private record Report(List<Row> streams, Row container) { }

    private record OtherTracks(List<Row> camera, List<Row> attachments) { }
}
