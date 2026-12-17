// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.AnalysisBudgetExceededException;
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
    private static final String STREAM_FIELDS = "stream=index,id,codec_type,codec_name,codec_tag_string,time_base,r_frame_rate,avg_frame_rate,field_order,"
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
        return layout(input, directory, report(input, directory, Duration.ofMinutes(2),
                "-show_data_hash", "SHA256", "-show_entries", STREAM_FIELDS), output);
    }

    record SampledLayout(Tracks tracks, List<Row> videoFrames, String containerDuration) { }

    static Optional<SampledLayout> readBoundedAnalysis(Path input, Path directory, String frameFields)
            throws IOException, InterruptedException {
        var report = readSampledReport(input, directory, frameFields);
        if (report.streams().stream().anyMatch(FfmpegTrackLayout::usesQualifiedSpecialTrack)) {
            return Optional.empty();
        }
        Tracks tracks = layout(input, directory, report, false);
        return Optional.of(new SampledLayout(tracks, report.videoFrames(),
                report.container() == null ? "" : report.container().field("duration")));
    }

    private static Report readSampledReport(Path input, Path directory, String frameFields)
            throws IOException, InterruptedException {
        var command = probe(input, "-probesize", "2097152", "-analyzeduration", "1500000",
                "-max_probe_packets", Integer.toString(BoundedMp4Metadata.DISCOVERY_PACKETS),
                "-read_intervals", "%+#" + BoundedMp4Metadata.PREFIX_PACKETS,
                "-err_detect", "explode", "-max_alloc", "33554432", "-show_data_hash", "SHA256",
                "-show_entries", STREAM_FIELDS + ":format=duration:frame=media_type:" + frameFields);
        MediaCommands.DiagnosticReport nativeReport;
        try {
            nativeReport = MediaCommands.runWithDiagnostics(directory, command, Duration.ofSeconds(12));
        } catch (IOException failure) {
            if (ConversionFailure.isTimeout(failure) || MediaCommands.exceededOutputLimit(failure)) {
                throw new AnalysisBudgetExceededException("The MP4 probe exceeded its time or report limit.", failure);
            }
            throw ConversionFailure.operation(ConversionFailure.Reason.MEDIA_TRACKS, failure);
        }
        Report report = parseReport(nativeReport.output());
        if (!nativeReport.diagnostics().isBlank()) {
            throw ConversionFailure.operation(ConversionFailure.Reason.VIDEO_DECODE,
                    new IOException("FFprobe reported an error while decoding the initial video interval."));
        }
        return report;
    }

    private static boolean usesQualifiedSpecialTrack(Row stream) {
        return FfmpegCameraTracks.supportedTrack(stream) || ("subtitle".equals(stream.field("codec_type"))
                && FfmpegTextSubtitles.isTx3g(stream.fields()));
    }

    private static Tracks layout(Path input, Path directory, Report report, boolean output)
            throws IOException, InterruptedException {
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
                : FfmpegCameraTracks.sourceMetadata(input, directory, video, container, other.camera(), audio);
        String containerStart = container == null ? "" : container.field("start_time");
        boolean mp4 = containerName.contains("mp4") && FfmpegCameraTracks.tag(container, "major_brand")
                .filter(brand -> !brand.equals("qt  ")).isPresent();
        return new Tracks(video, audio, subtitle, containerName.startsWith("matroska"), mp4, legacyProfile,
                containerStart, camera, other.attachments());
    }

    private static Report report(Path input, Path directory, Duration timeout, String... options)
            throws IOException, InterruptedException {
        try {
            return parseReport(MediaCommands.run(directory, probe(input, options), timeout));
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.MEDIA_TRACKS, failure);
        }
    }

    private static Report parseReport(String metadata) throws IOException, InterruptedException {
        Row container = null;
        var streams = new ArrayList<Row>();
        var videoFrames = new ArrayList<Row>();
        try (var rows = new ProbeRows(metadata, "stream", "chapter", "format", "frame")) {
            for (Row row; (row = rows.next()) != null; ) {
                switch (row.name()) {
                    case "format" -> container = row;
                    case "chapter" -> throw new UnsupportedSourceException(Reason.CHAPTERS,
                            "The file contains chapters outside the qualified profile.");
                    case "frame" -> {
                        if ("video".equals(row.field("media_type"))) {
                            videoFrames.add(row);
                        }
                    }
                    default -> streams.add(row);
                }
            }
        }
        return new Report(streams, container, videoFrames);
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

    private record Report(List<Row> streams, Row container, List<Row> videoFrames) { }

    private record OtherTracks(List<Row> camera, List<Row> attachments) { }
}
