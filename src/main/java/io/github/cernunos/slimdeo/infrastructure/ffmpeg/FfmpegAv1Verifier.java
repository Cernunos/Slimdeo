// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.LongConsumer;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.Av1Verifier;
import io.github.cernunos.slimdeo.application.ConversionFailure;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException.Reason;
import io.github.cernunos.slimdeo.application.VideoTreatment;
import io.github.cernunos.slimdeo.domain.PublicationEvidence;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.CheckResult;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.MediaCheck;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Proves alignment, signal preservation and quality before a staged AV1 file can be published. */
public final class FfmpegAv1Verifier implements Av1Verifier {
    private static final Duration MEDIA_TIMEOUT = Duration.ofHours(6);
    private static final BigDecimal MAX_TICK = new BigDecimal("0.001");
    private static final Set<String> SDR_TRANSFERS = Set.of("", "bt709", "gamma22", "gamma28", "smpte170m",
            "smpte240m", "iec61966-2-1", "iec61966-2-4", "bt1361e", "bt2020-10", "bt2020-12");
    private static final Set<String> LOG_TRANSFERS = Set.of("log", "log100", "log316", "log_sqrt");
    private static final String PICTURE_FIELDS = "width,height,pix_fmt,sample_aspect_ratio,"
            + "color_range,color_space,color_transfer,color_primaries,chroma_location";
    private static final String STREAM_FIELDS = "stream=index,codec_type,codec_name,codec_tag_string,time_base,r_frame_rate,field_order,"
            + "sample_rate,channels,channel_layout,bits_per_raw_sample,extradata_hash," + PICTURE_FIELDS
            + ":stream_disposition:stream_tags:stream_side_data=side_data_type:chapter=id:format=format_name:format_tags";
    private static final String FRAME_FIELDS = "frame=pts,duration,pkt_duration,interlaced_frame,repeat_pict,"
            + PICTURE_FIELDS + ":frame_side_data=side_data_type";
    private static final String PACKET_FIELDS = "packet=pts,duration,data_hash,flags"
            + ":packet_side_data=side_data_type,skip_samples,discard_padding,skip_reason,discard_reason";

    @Override
    public Duration validateSource(Path source, Path workDirectory) throws IOException, InterruptedException {
        return validateSource(source, workDirectory, AudioMode.COPY);
    }

    @Override
    public Duration validateSource(Path source, Path workDirectory, AudioMode requestedAudio)
            throws IOException, InterruptedException {
        return validateSource(source, workDirectory, requestedAudio, VideoTreatment.PRESERVE);
    }

    @Override
    public Duration validateSource(Path source, Path workDirectory, AudioMode requestedAudio, VideoTreatment treatment)
            throws IOException, InterruptedException {
        return inspectSource(source, workDirectory, requestedAudio, treatment,
                workDirectory.resolve("source-frames.xml")).duration();
    }

    @Override
    public PreparedSource prepareSource(Path source, Path workDirectory, AudioMode requestedAudio)
            throws IOException, InterruptedException {
        return prepareSource(source, workDirectory, requestedAudio, true, VideoTreatment.PRESERVE);
    }

    @Override
    public PreparedSource prepareSource(Path source, Path workDirectory, AudioMode requestedAudio, boolean reuseInspections,
                                        VideoTreatment treatment) throws IOException, InterruptedException {
        if (!reuseInspections) {
            var duration = validateSource(source, workDirectory, requestedAudio, treatment);
            return new PreparedMedia(source, workDirectory, requestedAudio, treatment, duration, Optional.empty());
        }
        Path frames = Files.createTempFile(workDirectory, "inspected-source-frames-", ".xml");
        var inspection = inspectSource(source, workDirectory, requestedAudio, treatment, frames);
        return new PreparedMedia(source, workDirectory, requestedAudio, treatment, inspection.duration(),
                Optional.of(inspection));
    }

    private static SourceInspection inspectSource(Path source, Path workDirectory, AudioMode requestedAudio,
                                                  VideoTreatment treatment, Path frameReport)
            throws IOException, InterruptedException {
        Tracks tracks = readTracks(source, workDirectory, false);
        Row video = tracks.video();
        boolean implicitLimitedRange = "h264".equals(video.field("codec_name"));
        var format = FfmpegPictureFormat.from(video).requireSupported();
        FfmpegAv1Encoder.requireAvailable(format, workDirectory);
        boolean lutApplied = treatment.lut().isPresent();
        String transfer = video.field("color_transfer");
        boolean explicitLog = LOG_TRANSFERS.contains(transfer) && (tracks.camera().declaresSLog3() || lutApplied);
        if (!SDR_TRANSFERS.contains(transfer) && !explicitLog) {
            throw new UnsupportedSourceException(Reason.UNSUPPORTED_COLOR_TRANSFER,
                    "The input declares a transfer characteristic outside the qualified SDR or S-Log3 profile.");
        }
        if (lutApplied) {
            FfmpegLut.requireInputProfile(video);
        }
        if (!progressive(video.field("field_order"))) {
            throw new UnsupportedSourceException(Reason.INTERLACED_VIDEO, "The input must be progressive.");
        }
        if (!video.sideData().isEmpty()) {
            throw new UnsupportedSourceException(Reason.UNSUPPORTED_VIDEO_METADATA,
                    "The input has additional video signal metadata outside the qualified profile.");
        }
        if (tracks.audio().isPresent()) {
            Row audio = tracks.audio().orElseThrow();
            FfmpegAudio.requireTranscodable(audio, FfmpegAudio.resolvedMode(requestedAudio, audio));
        }
        BigDecimal period = ratio(video.field("r_frame_rate"), "source frame rate");
        period = BigDecimal.ONE.divide(period, MathContext.DECIMAL128);
        BigDecimal timeBase = timeBase(video);
        BigDecimal tolerance = timeBase.min(MAX_TICK);
        decodeFrameReport(source, workDirectory, frameReport);
        try (var frames = new ProbeRows(frameReport, "frame")) {
            Row first = frames.next();
            if (first == null) {
                throw new UnsupportedSourceException(Reason.NO_DECODABLE_FRAMES, "The input has no decodable video frames.");
            }
            long firstPts = first.number("pts");
            long index = 0;
            BigDecimal end = BigDecimal.ZERO;
            for (Row frame = first; frame != null; frame = frames.next()) {
                long duration = positiveDuration(frame);
                BigDecimal start = time(frame.number("pts"), timeBase).subtract(time(firstPts, timeBase));
                BigDecimal actualDuration = time(duration, timeBase);
                if (!"0".equals(frame.field("interlaced_frame"))) {
                    throw new UnsupportedSourceException(Reason.INTERLACED_VIDEO, "The input has interlaced frames.");
                }
                if (!geometry(frame).equals(geometry(video))
                        || !color(frame, implicitLimitedRange).equals(color(video, implicitLimitedRange))) {
                    throw new UnsupportedSourceException(Reason.VIDEO_FORMAT_CHANGES,
                            "The picture format or color parameters change during the input.");
                }
                if (!videoFrameSideDataSupported(frame)) {
                    throw new UnsupportedSourceException(Reason.UNSUPPORTED_VIDEO_METADATA,
                            "The input frames have additional video signal metadata outside the qualified profile.");
                }
                if (!"0".equals(frame.field("repeat_pict"))
                        || !close(start, period.multiply(BigDecimal.valueOf(index)), tolerance)
                        || !close(actualDuration, period, tolerance)) {
                    throw new UnsupportedSourceException(Reason.UNSUPPORTED_FRAME_TIMING,
                            "The input frame timestamps or durations do not follow a constant cadence.");
                }
                end = start.add(actualDuration);
                index++;
            }
            long nanos = end.movePointRight(9).setScale(0, RoundingMode.HALF_UP).longValueExact();
            return new SourceInspection(tracks, frameReport, Duration.ofNanos(nanos), index);
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.VIDEO_DECODE, failure);
        } catch (ArithmeticException tooLong) {
            throw new IOException("The input duration cannot be represented", tooLong);
        }
    }

    @Override
    public PublicationEvidence verify(Path source, Path candidate, Path workDirectory)
            throws IOException, InterruptedException {
        return verify(source, candidate, workDirectory, AudioMode.COPY);
    }

    @Override
    public PublicationEvidence verify(Path source, Path candidate, Path workDirectory, AudioMode requestedAudio)
            throws IOException, InterruptedException {
        return verify(source, candidate, workDirectory, requestedAudio, VideoTreatment.PRESERVE,
                Optional.empty(), frames -> { });
    }

    private static PublicationEvidence verify(Path source, Path candidate, Path workDirectory, AudioMode requestedAudio,
                                              VideoTreatment treatment, Optional<SourceInspection> inspection,
                                              LongConsumer progress)
            throws IOException, InterruptedException {
        long sourceBytes = Files.size(source);
        long candidateBytes = Files.size(candidate);
        if (sourceBytes <= 0 || candidateBytes <= 0) {
            throw new IOException("The source and candidate must be nonempty");
        }
        Tracks original = inspection.isPresent() ? inspection.orElseThrow().tracks() : readTracks(source, workDirectory, false);
        Tracks converted;
        try {
            converted = readTracks(candidate, workDirectory, true);
        } catch (UnsupportedSourceException invalidLayout) {
            return rejected(sourceBytes, candidateBytes, MediaCheck.TRACKS);
        }

        Row originalVideo = original.video();
        Row convertedVideo = converted.video();
        boolean lutApplied = treatment.lut().isPresent();
        if (!"av1".equals(convertedVideo.field("codec_name")) || !converted.matroska()
                || !originalVideo.disposition().equals(convertedVideo.disposition())
                || original.audio().isPresent() != converted.audio().isPresent()
                || !original.camera().matchesRenderingTags(converted.camera(), lutApplied)
                || !treatment.lut().map(VideoTreatment.Lut::sha256)
                        .equals(FfmpegCameraTracks.tag(convertedVideo, "slimdeo_lut_sha256"))) {
            return rejected(sourceBytes, candidateBytes, MediaCheck.TRACKS);
        }
        if (!geometry(originalVideo).equals(geometry(convertedVideo))) {
            return rejected(sourceBytes, candidateBytes, MediaCheck.DIMENSIONS);
        }
        boolean implicitLimitedRange = "h264".equals(originalVideo.field("codec_name"));
        if (!outputColor(originalVideo, implicitLimitedRange, lutApplied).equals(color(convertedVideo, implicitLimitedRange))
                || !convertedVideo.sideData().isEmpty()) {
            return rejected(sourceBytes, candidateBytes, MediaCheck.COLOR);
        }
        Path originalFrames = inspection.isPresent() ? inspection.orElseThrow().frames()
                : decodeFrameReport(source, workDirectory, workDirectory.resolve("source-frames.xml"));
        var frames = compareFrames(originalFrames, candidate, workDirectory, originalVideo, convertedVideo, lutApplied);
        if (frames instanceof FrameMismatch mismatch) {
            return rejected(sourceBytes, candidateBytes, mismatch.check());
        }
        var alignment = (Alignment) frames;
        if (original.audio().isPresent() && !compareAudio(source, candidate, workDirectory, alignment,
                original.audio().orElseThrow(), converted.audio().orElseThrow(), requestedAudio)) {
            return rejected(sourceBytes, candidateBytes, MediaCheck.TRACKS);
        }
        if (!cameraArchiveMatches(source, workDirectory, original.camera(), converted.attachments(), lutApplied)) {
            return new PublicationEvidence(sourceBytes, candidateBytes, Optional.empty(),
                    Map.of(MediaCheck.TRACKS, CheckResult.FAILED, MediaCheck.CAMERA_ARCHIVE, CheckResult.FAILED));
        }

        BigDecimal period = BigDecimal.ONE.divide(ratio(originalVideo.field("r_frame_rate"), "source frame rate"),
                MathContext.DECIMAL128);
        Duration framePeriod = Duration.ofNanos(period.movePointRight(9).setScale(0, RoundingMode.HALF_UP).longValueExact());
        var lut = FfmpegLut.prepare(treatment, workDirectory);
        var report = VmafScorer.measureFullVideo(source, candidate, workDirectory, MEDIA_TIMEOUT, framePeriod,
                FfmpegPictureFormat.from(originalVideo), alignment.frames(), progress, lut);
        var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
        for (MediaCheck check : MediaCheck.values()) {
            checks.put(check, CheckResult.PASSED);
        }
        return new PublicationEvidence(sourceBytes, candidateBytes, Optional.of(report.measurement()), checks,
                converted.audio().map(track -> track.field("codec_name")), OptionalLong.of(alignment.frames()),
                report.chroma());
    }

    private static PublicationEvidence rejected(long sourceBytes, long candidateBytes, MediaCheck reason) {
        return new PublicationEvidence(sourceBytes, candidateBytes, Optional.empty(),
                Map.of(reason, CheckResult.FAILED));
    }

    private static boolean cameraArchiveMatches(Path source, Path directory, FfmpegCameraTracks.Metadata camera,
                                                List<Row> attachments, boolean lutApplied)
            throws IOException, InterruptedException {
        if (!camera.needsArchive(lutApplied)) {
            return attachments.isEmpty();
        }
        if (attachments.isEmpty()) {
            return false;
        }
        var actual = attachments.stream().map(row -> new CameraArchiveParts.Signature(
                FfmpegCameraTracks.tag(row, "filename").orElse(""),
                FfmpegCameraTracks.tag(row, "mimetype").orElse(""), row.field("extradata_hash"))).toList();
        try {
            return FfmpegCameraTracks.expectedArchiveParts(source, directory).equals(actual);
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.CAMERA_ARCHIVE, failure);
        }
    }

    private static Tracks readTracks(Path input, Path directory, boolean output) throws IOException, InterruptedException {
        String metadata;
        try {
            metadata = MediaCommands.run(directory,
                    probe(input, "-show_data_hash", "SHA256", "-show_entries", STREAM_FIELDS), Duration.ofMinutes(2));
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.MEDIA_TRACKS, failure);
        }
        Row video = null;
        Row audio = null;
        Row container = null;
        var attachments = new ArrayList<Row>();
        var cameraTracks = new ArrayList<Row>();
        try (var rows = new ProbeRows(metadata, "stream", "chapter", "format")) {
            for (Row row; (row = rows.next()) != null; ) {
                if ("format".equals(row.name())) {
                    container = row;
                } else if ("chapter".equals(row.name())) {
                    throw new UnsupportedSourceException(Reason.CHAPTERS,
                            "The input contains chapters outside the qualified profile.");
                } else if ("video".equals(row.field("codec_type"))
                        && !"1".equals(row.disposition().get("attached_pic"))) {
                    if (video != null) {
                        throw new UnsupportedSourceException(Reason.MULTIPLE_VIDEO_TRACKS,
                                "The input has more than one video track.");
                    }
                    video = row;
                } else if ("audio".equals(row.field("codec_type"))) {
                    if (audio != null) {
                        throw new UnsupportedSourceException(Reason.MULTIPLE_AUDIO_TRACKS,
                                "The input has more than one audio track.");
                    }
                    audio = row;
                } else if (!output && FfmpegCameraTracks.supportedTrack(row)) {
                    cameraTracks.add(row);
                } else if (output && FfmpegCameraTracks.knownAttachment(row)) {
                    attachments.add(row);
                } else {
                    throw unsupportedTrack(row);
                }
            }
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.MEDIA_TRACKS, failure);
        }
        if (video == null) {
            throw new UnsupportedSourceException(Reason.NO_VIDEO, "The input has no video track.");
        }
        boolean matroska = container != null && container.field("format_name").startsWith("matroska");
        var camera = output ? FfmpegCameraTracks.metadata(video, container, cameraTracks)
                : FfmpegCameraTracks.sourceMetadata(input, video, container, cameraTracks);
        return new Tracks(video, Optional.ofNullable(audio), matroska, camera, List.copyOf(attachments));
    }

    private static UnsupportedSourceException unsupportedTrack(Row row) {
        return switch (row.field("codec_tag_string")) {
            case "tmcd" -> new UnsupportedSourceException(Reason.TIMECODE_TRACK,
                    "The input has a dedicated timecode track.");
            case "rtmd" -> new UnsupportedSourceException(Reason.CAMERA_METADATA_TRACK,
                    "The input has a dedicated camera metadata track.");
            default -> new UnsupportedSourceException(Reason.ADDITIONAL_TRACK,
                    "The input has a track outside the qualified video and audio layout.");
        };
    }

    private static FrameComparison compareFrames(Path originalReport, Path candidate, Path directory, Row original,
                                                 Row converted, boolean lutApplied)
            throws IOException, InterruptedException {
        Path convertedReport = decodeFrameReport(candidate, directory, directory.resolve("candidate-frames.xml"));
        BigDecimal sourceTimeBase = timeBase(original);
        BigDecimal candidateTimeBase = timeBase(converted);
        BigDecimal tolerance = tolerance(sourceTimeBase, candidateTimeBase);
        boolean implicitLimitedRange = "h264".equals(original.field("codec_name"));
        try (var originals = new ProbeRows(originalReport, "frame");
             var conversions = new ProbeRows(convertedReport, "frame")) {
            long frames = 0;
            BigDecimal sourceOrigin = BigDecimal.ZERO;
            BigDecimal candidateOrigin = BigDecimal.ZERO;
            for (;;) {
                Row before = originals.next();
                Row after = conversions.next();
                if (before == null || after == null) {
                    return before == null && after == null && frames > 0
                            ? new Alignment(frames, sourceOrigin, candidateOrigin)
                            : new FrameMismatch(MediaCheck.TIMELINE);
                }
                BigDecimal sourcePts = time(before.number("pts"), sourceTimeBase);
                BigDecimal candidatePts = time(after.number("pts"), candidateTimeBase);
                if (frames == 0) {
                    sourceOrigin = sourcePts;
                    candidateOrigin = candidatePts;
                }
                if (!geometry(before).equals(geometry(after))) {
                    return new FrameMismatch(MediaCheck.DIMENSIONS);
                }
                if (!videoFrameSideDataSupported(after)
                        || !outputColor(before, implicitLimitedRange, lutApplied).equals(color(after, implicitLimitedRange))) {
                    return new FrameMismatch(MediaCheck.COLOR);
                }
                if (!progressiveFrame(before) || !progressiveFrame(after)
                        || !close(sourcePts.subtract(sourceOrigin), candidatePts.subtract(candidateOrigin), tolerance)
                        || !close(time(positiveDuration(before), sourceTimeBase),
                                time(positiveDuration(after), candidateTimeBase), tolerance)) {
                    return new FrameMismatch(MediaCheck.TIMELINE);
                }
                frames++;
            }
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.VIDEO_DECODE, failure);
        }
    }

    private static boolean compareAudio(Path source, Path candidate, Path directory, Alignment video,
                                        Row original, Row converted, AudioMode requested) throws IOException, InterruptedException {
        var mode = FfmpegAudio.resolvedMode(requested, original);
        try {
            if (mode != AudioMode.COPY) {
                return FfmpegAudio.compareTranscoded(source, candidate, directory, original, converted, mode,
                        video.sourceOrigin(), video.candidateOrigin(), MEDIA_TIMEOUT);
            }
            return compareCopiedAudio(source, candidate, directory, video, original, converted);
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.MEDIA_TRACKS, failure);
        }
    }

    private static boolean compareCopiedAudio(Path source, Path candidate, Path directory, Alignment video,
                                              Row original, Row converted) throws IOException, InterruptedException {
        if (!audioProperties(original).equals(audioProperties(converted))
                || !original.disposition().equals(converted.disposition())
                || !original.sideData().equals(converted.sideData())) {
            return false;
        }
        Path originalReport = audioPacketReport(source, directory, "source-audio.xml");
        Path convertedReport = audioPacketReport(candidate, directory, "candidate-audio.xml");
        BigDecimal originalTimeBase = timeBase(original);
        BigDecimal candidateTimeBase = timeBase(converted);
        BigDecimal tolerance = tolerance(originalTimeBase, candidateTimeBase);
        try (var originals = new ProbeRows(originalReport, "packet");
             var conversions = new ProbeRows(convertedReport, "packet")) {
            boolean containsAudio = false;
            for (;;) {
                Row before = originals.next();
                Row after = conversions.next();
                if (before == null || after == null) {
                    if (before != null || after != null || !containsAudio) {
                        return false;
                    }
                    break;
                }
                String originalHash = before.field("data_hash");
                if (!originalHash.startsWith("SHA256:") || originalHash.length() != 71
                        || !originalHash.equals(after.field("data_hash"))
                        || !before.field("flags").equals(after.field("flags"))
                        || !before.sideData().equals(after.sideData())
                        || !close(time(before.number("pts"), originalTimeBase).subtract(video.sourceOrigin()),
                                time(after.number("pts"), candidateTimeBase).subtract(video.candidateOrigin()),
                                tolerance)
                        || !close(time(positiveDuration(before), originalTimeBase),
                                time(positiveDuration(after), candidateTimeBase), tolerance)) {
                    return false;
                }
                containsAudio = true;
            }
        }
        MediaCommands.run(directory, List.of("ffmpeg", "-hide_banner", "-nostdin", "-v", "error", "-xerror",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-i", candidate.toAbsolutePath().toString(), "-map", "0:a:0",
                "-f", "null", "-"), MEDIA_TIMEOUT);
        return true;
    }

    private static Path decodeFrameReport(Path input, Path directory, Path report)
            throws IOException, InterruptedException {
        try {
            MediaCommands.runToFile(directory, probe(input, "-err_detect", "explode", "-select_streams", "v:0",
                    "-show_entries", FRAME_FIELDS), MEDIA_TIMEOUT, report);
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.VIDEO_DECODE, failure);
        }
        return report;
    }

    private static Path audioPacketReport(Path input, Path directory, String fileName)
            throws IOException, InterruptedException {
        Path report = directory.resolve(fileName);
        MediaCommands.runToFile(directory, probe(input, "-select_streams", "a:0", "-show_data_hash", "SHA256",
                "-show_entries", PACKET_FIELDS), MEDIA_TIMEOUT, report);
        return report;
    }

    private static List<String> probe(Path input, String... options) {
        var command = new ArrayList<>(List.of("ffprobe", "-v", "error", "-protocol_whitelist", "file",
                "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS));
        Collections.addAll(command, options);
        Collections.addAll(command, "-of", "xml", "-i", input.toAbsolutePath().toString());
        return command;
    }

    private static List<String> geometry(Row row) {
        String aspect = row.field("sample_aspect_ratio");
        if (aspect.isEmpty() || "0:1".equals(aspect)) {
            // An omitted SAR and an explicit square-pixel SAR have the same default display geometry.
            aspect = "1:1";
        }
        return List.of(row.field("width"), row.field("height"), aspect);
    }

    private static PictureColor color(Row row, boolean implicitLimitedRange) {
        // H.264 Annex E infers limited range when video_full_range_flag is absent.
        String range = FfmpegPictureFormat.effectiveRange(row.field("pix_fmt"), row.field("color_range"), implicitLimitedRange);
        return new PictureColor(FfmpegPictureFormat.normalizedPixels(row.field("pix_fmt")), range,
                row.field("color_space"), row.field("color_transfer"),
                row.field("color_primaries"), row.field("chroma_location"));
    }

    private static PictureColor outputColor(Row original, boolean implicitLimitedRange, boolean lutApplied) {
        if (lutApplied) {
            return new PictureColor(FfmpegPictureFormat.normalizedPixels(original.field("pix_fmt")),
                    FfmpegLut.OUTPUT_RANGE, FfmpegLut.OUTPUT_MATRIX, FfmpegLut.OUTPUT_TRANSFER,
                    FfmpegLut.OUTPUT_PRIMARIES, original.field("chroma_location"));
        }
        return color(original, implicitLimitedRange);
    }

    private static List<String> audioProperties(Row row) throws IOException {
        return List.of(row.field("codec_name"), row.field("sample_rate"), row.field("channels"),
                FfmpegAudio.layout(row, Math.toIntExact(row.number("channels"))), row.field("extradata_hash"));
    }

    private static boolean progressive(String fieldOrder) {
        return fieldOrder.isEmpty() || "progressive".equals(fieldOrder);
    }

    private static boolean progressiveFrame(Row row) {
        return "0".equals(row.field("interlaced_frame")) && "0".equals(row.field("repeat_pict"));
    }

    private static boolean videoFrameSideDataSupported(Row row) {
        // The usual x264/x265 encoder identification SEI is not video format or color signaling.
        return row.sideData().stream().allMatch(data -> "H.26[45] User Data Unregistered SEI message"
                .equals(data.get("side_data_type")));
    }

    private static long positiveDuration(Row row) throws IOException {
        long duration = row.duration();
        if (duration <= 0) {
            throw new IOException("ffprobe did not report a positive media duration");
        }
        return duration;
    }

    private static BigDecimal ratio(String value, String name) throws IOException {
        String[] parts = value.split("/", -1);
        try {
            if (parts.length != 2) {
                throw new NumberFormatException("Missing rational denominator");
            }
            BigDecimal numerator = BigDecimal.valueOf(Long.parseLong(parts[0]));
            BigDecimal denominator = BigDecimal.valueOf(Long.parseLong(parts[1]));
            if (numerator.signum() <= 0 || denominator.signum() <= 0) {
                throw new NumberFormatException("Time scale components must be positive");
            }
            return numerator.divide(denominator, MathContext.DECIMAL128);
        } catch (NumberFormatException failure) {
            throw new IOException("ffprobe did not report a valid " + name, failure);
        }
    }

    private static BigDecimal timeBase(Row stream) throws IOException {
        return ratio(stream.field("time_base"), "stream time base");
    }

    private static BigDecimal time(long ticks, BigDecimal timeBase) {
        return timeBase.multiply(BigDecimal.valueOf(ticks));
    }

    private static BigDecimal tolerance(BigDecimal original, BigDecimal converted) {
        // Matroska and the input muxer may use different clocks. Allow at most a millisecond of quantization.
        return original.max(converted).min(MAX_TICK);
    }

    private static boolean close(BigDecimal first, BigDecimal second, BigDecimal tolerance) {
        return first.subtract(second).abs().compareTo(tolerance) <= 0;
    }

    private record PictureColor(String pixels, String range, String matrix, String transfer, String primaries, String chroma) { }

    private record Tracks(Row video, Optional<Row> audio, boolean matroska, FfmpegCameraTracks.Metadata camera,
                          List<Row> attachments) { }

    private record SourceInspection(Tracks tracks, Path frames, Duration duration, long frameCount) { }

    private record PreparedMedia(Path source, Path workDirectory, AudioMode audioMode, VideoTreatment treatment,
                                 Duration duration, Optional<SourceInspection> inspection)
            implements PreparedSource {
        @Override
        public OptionalLong frameCount() {
            return inspection.isPresent() ? OptionalLong.of(inspection.orElseThrow().frameCount()) : OptionalLong.empty();
        }

        @Override
        public PublicationEvidence verify(Path candidate) throws IOException, InterruptedException {
            return verify(candidate, frames -> { });
        }

        @Override
        public PublicationEvidence verify(Path candidate, LongConsumer progress) throws IOException, InterruptedException {
            return FfmpegAv1Verifier.verify(source, candidate, workDirectory, audioMode, treatment, inspection, progress);
        }
    }

    private sealed interface FrameComparison permits Alignment, FrameMismatch { }

    private record Alignment(long frames, BigDecimal sourceOrigin, BigDecimal candidateOrigin)
            implements FrameComparison { }

    private record FrameMismatch(MediaCheck check) implements FrameComparison { }
}
