// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Preserves camera data that has no native Matroska track as a checked archival attachment. */
public final class FfmpegCameraTracks {
    private static final Duration METADATA_TIMEOUT = Duration.ofMinutes(2);
    private static final Duration DATA_TIMEOUT = Duration.ofHours(2);
    private static final Pattern SMPTE_START = Pattern.compile("[0-9]{2}:[0-5][0-9]:[0-5][0-9][:;][0-9]{2}");
    private static final String LOG = "s[-_ ]?log3";
    private static final String GAMUT = "s[-_ ]?gamut3(?:[.]cine)?";
    private static final Pattern SIGNAL_TOKEN = Pattern.compile(LOG + "|" + GAMUT, Pattern.CASE_INSENSITIVE);
    private static final Pattern SLOG3 = Pattern.compile(LOG, Pattern.CASE_INSENSITIVE);
    private static final Pattern CAPTURE_SIGNAL = Pattern.compile(LOG + "|" + GAMUT + "|"
            + GAMUT + "\\s*/\\s*" + LOG + "|" + LOG + "\\s*/\\s*" + GAMUT, Pattern.CASE_INSENSITIVE);
    private static final Pattern SAFE_TAG_NAME = Pattern.compile("[a-z0-9._-]{1,128}");
    private static final Set<String> SUPPORTED_TAGS = Set.of("tmcd", "rtmd", TimedMetadataProfile.QUICKTIME_MEBX.tag(),
            TimedMetadataProfile.PIXEL_METT.tag());

    private FfmpegCameraTracks() {
    }

    record Metadata(List<Row> tracks, Optional<String> timecode, Map<String, String> videoTags,
                    Map<String, String> containerTags, boolean hasZeroDurationPixelSamples) {
        Metadata(List<Row> tracks, Optional<String> timecode, Map<String, String> videoTags,
                 Map<String, String> containerTags) {
            this(tracks, timecode, videoTags, containerTags, false);
        }

        boolean needsArchive(boolean lutApplied) {
            return lutApplied || !tracks.isEmpty();
        }

        Optional<TimedMetadataProfile> timedProfile() {
            return TimedMetadataProfile.detect(dataTags(tracks));
        }

        boolean requiresPixelTimingProof() {
            return hasZeroDurationPixelSamples || timedProfile().equals(Optional.of(TimedMetadataProfile.PIXEL_SLOW_MOTION));
        }

        boolean declaresSLog3() {
            return Stream.of(videoTags, containerTags).flatMap(tags -> tags.values().stream())
                    .map(String::strip).filter(value -> CAPTURE_SIGNAL.matcher(value).matches())
                    .anyMatch(value -> SLOG3.matcher(value).find());
        }

        boolean matchesRenderingTags(Metadata output, boolean lutApplied) {
            return timecode.equals(output.timecode)
                    && (lutApplied ? output.videoTags.isEmpty() && output.containerTags.isEmpty()
                                  : videoTags.equals(output.videoTags) && containerTags.equals(output.containerTags));
        }
    }

    static boolean supportedTrack(Row row) {
        return supportsSourceDataTrack(row.field("codec_type"), row.field("codec_tag_string"));
    }

    public static boolean supportsSourceDataTrack(String type, String codecTag) {
        return "data".equals(type) && SUPPORTED_TAGS.contains(codecTag);
    }

    static boolean knownAttachment(Row row) {
        return "attachment".equals(row.field("codec_type"))
                && CameraArchiveParts.known(tag(row, "filename").orElse(""), tag(row, "mimetype").orElse(""));
    }

    static Metadata metadata(Row video, Row container, List<Row> tracks) throws UnsupportedSourceException {
        return metadata(video, container, tracks, false);
    }

    private static Metadata metadata(Row video, Row container, List<Row> tracks, boolean hasZeroDurationPixelSamples)
            throws UnsupportedSourceException {
        var timecode = tag(video, "timecode");
        var timecodeTracks = tracks.stream().filter(row -> "tmcd".equals(row.field("codec_tag_string"))).toList();
        if (timecodeTracks.size() > 1) {
            throw new UnsupportedSourceException(Reason.TIMECODE_TRACK, "More than one timecode track was found.");
        }
        if (!timecodeTracks.isEmpty()) {
            var trackLabel = tag(timecodeTracks.getFirst(), "timecode");
            if (trackLabel.filter(value -> !SMPTE_START.matcher(value).matches()).isPresent()
                    || (timecode.isPresent() && trackLabel.isPresent() && !timecode.equals(trackLabel))) {
                throw new UnsupportedSourceException(Reason.TIMECODE_TRACK, "The video and timecode labels are inconsistent.");
            }
            timecode = timecode.or(() -> trackLabel);
        }
        if (timecode.isEmpty()) {
            var cameraLabels = tracks.stream().filter(row -> "rtmd".equals(row.field("codec_tag_string")))
                    .flatMap(row -> tag(row, "timecode").stream()).filter(label -> fitsCadence(video, label))
                    .distinct().toList();
            if (cameraLabels.size() == 1) {
                timecode = Optional.of(cameraLabels.getFirst());
            }
        }
        return new Metadata(List.copyOf(tracks), timecode, captureTags(video), captureTags(container),
                hasZeroDurationPixelSamples);
    }

    static Metadata sourceMetadata(Path source, Path directory, Row video, Row container, List<Row> tracks, Optional<Row> audio)
            throws IOException, InterruptedException {
        var tags = dataTags(tracks);
        var timedProfile = TimedMetadataProfile.detect(tags);
        boolean hasZeroDurationPixelSamples = false;
        if (timedProfile.isPresent()) {
            var profile = timedProfile.orElseThrow();
            requireTimedVideoColor(source, directory, video, tags, profile);
            profile.requireLayout(video.fields(), audio.map(Row::fields).orElse(Map.of()), tags);
            hasZeroDurationPixelSamples = !QuickTimeTimedMetadata.read(source, profile).terminalSamples().isEmpty();
        }
        return withSonyCaptureTags(metadata(video, container, tracks, hasZeroDurationPixelSamples),
                sonyMetadata(source, tracks));
    }

    private static void requireTimedVideoColor(Path source, Path directory, Row video, List<String> tags,
                                               TimedMetadataProfile profile) throws IOException, InterruptedException {
        String sampleEntry = video.field("codec_tag_string");
        if (profile == TimedMetadataProfile.PIXEL_SLOW_MOTION && TimedMetadataProfile.hasLimitedSrgbPixelColor(video.fields())) {
            Mp4HevcTransferInspector.requireLimitedSrgb(source, directory, sampleEntry);
        } else if (Mp4HevcTransferInspector.inspect(source, directory, video.field("codec_name"), sampleEntry, tags).isPresent()) {
            throw Mp4HevcTransferInspector.transferConflict();
        }
    }

    private static List<String> dataTags(List<Row> tracks) {
        return tracks.stream().map(track -> track.field("codec_tag_string")).toList();
    }

    static void checkVideoClock(Metadata metadata, Row video, Row firstFrame) throws UnsupportedSourceException {
        var profile = metadata.timedProfile();
        if (profile.isPresent() && !video.field("start_pts").equals(firstFrame.field("pts"))) {
            throw profile.orElseThrow().ineligible("The declared video start does not match the first decoded image.");
        }
    }

    public static boolean supportsSourceCameraProfile(Map<String, String> video, Map<String, String> audio,
                                                      List<String> dataTags) {
        return TimedMetadataProfile.detect(dataTags).map(profile -> profile.matches(video, audio, dataTags)).orElse(true);
    }

    private static Optional<SonyNonRealtimeMetadata> sonyMetadata(Path source, List<Row> tracks) throws IOException {
        return tracks.stream().anyMatch(row -> "rtmd".equals(row.field("codec_tag_string")))
                ? SonyNonRealtimeMetadata.read(source) : Optional.empty();
    }

    private static Metadata withSonyCaptureTags(Metadata metadata, Optional<SonyNonRealtimeMetadata> sony) {
        if (sony.isEmpty()) {
            return metadata;
        }
        var tags = new HashMap<>(metadata.containerTags());
        sony.orElseThrow().captureTags().forEach(tags::putIfAbsent);
        return new Metadata(metadata.tracks(), metadata.timecode(), metadata.videoTags(), Map.copyOf(tags),
                metadata.hasZeroDurationPixelSamples());
    }

    static List<Path> addOutputOptions(List<String> command, Path source, Path directory, boolean lutApplied)
            throws IOException, InterruptedException {
        var report = readMetadata(source, directory);
        var metadata = report.metadata();
        metadata.timecode().ifPresent(timecode -> command.addAll(List.of("-metadata:s:v:0", "timecode=" + timecode)));
        if (lutApplied) {
            clearRenderingTags(command, "-metadata:s:v:0", metadata.videoTags().keySet());
            clearRenderingTags(command, "-metadata:g", metadata.containerTags().keySet());
        } else if (report.sony().isPresent()) {
            // These capture tags are declared by Sony's metadata box and may be absent from ffprobe's tags.
            for (String name : report.sony().orElseThrow().captureTags().keySet()) {
                command.addAll(List.of("-metadata:g", name + "=" + metadata.containerTags().get(name)));
            }
        }
        if (!metadata.needsArchive(lutApplied)) {
            return List.of();
        }
        List<CameraArchiveParts.Part> parts;
        try {
            parts = CameraArchiveParts.materialize(archive(source, directory, report));
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.CAMERA_ARCHIVE, failure);
        }
        for (int index = 0; index < parts.size(); index++) {
            var part = parts.get(index);
            String stream = "-metadata:s:t:" + index;
            command.addAll(List.of("-attach", part.path().toAbsolutePath().toString(),
                    stream, "filename=" + part.name(), stream, "mimetype=" + part.mimeType()));
        }
        return parts.stream().map(CameraArchiveParts.Part::path).toList();
    }

    private static void clearRenderingTags(List<String> command, String option, Set<String> names)
            throws UnsupportedSourceException {
        for (String name : names) {
            if (!SAFE_TAG_NAME.matcher(name).matches()) {
                throw new UnsupportedSourceException(Reason.CAMERA_METADATA_TRACK,
                        "A source rendering tag cannot be mapped safely.");
            }
            command.addAll(List.of(option, name + "="));
        }
    }

    static boolean archiveMatches(Path source, Path directory, Metadata camera, List<Row> attachments, boolean lutApplied)
            throws IOException, InterruptedException {
        if (!camera.needsArchive(lutApplied)) {
            return attachments.isEmpty();
        }
        if (attachments.isEmpty()) {
            return false;
        }
        var actual = attachments.stream().map(row -> new CameraArchiveParts.Signature(
                tag(row, "filename").orElse(""), tag(row, "mimetype").orElse(""), row.field("extradata_hash"))).toList();
        try {
            return expectedArchiveParts(source, directory).equals(actual);
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.CAMERA_ARCHIVE, failure);
        }
    }

    private static List<CameraArchiveParts.Signature> expectedArchiveParts(Path source, Path directory)
            throws IOException, InterruptedException {
        Path attachment = archive(source, directory, readMetadata(source, directory));
        try {
            return CameraArchiveParts.signatures(attachment);
        } finally {
            Files.deleteIfExists(attachment);
        }
    }

    private static SourceReport readMetadata(Path source, Path directory) throws IOException, InterruptedException {
        String report = MediaCommands.run(directory, probe(source, "-show_entries",
                "stream=index,id,codec_type,codec_tag_string,start_pts,time_base,pix_fmt,color_range,color_space,color_transfer,color_primaries,r_frame_rate"
                        + ":stream_tags:format_tags"), METADATA_TIMEOUT);
        Row video = null;
        Row container = null;
        var tracks = new ArrayList<Row>();
        try (var rows = new ProbeRows(report, "stream", "format")) {
            for (Row row; (row = rows.next()) != null; ) {
                if (row.name().equals("format")) {
                    container = row;
                } else if (video == null && "video".equals(row.field("codec_type"))) {
                    video = row;
                } else if (supportedTrack(row)) {
                    tracks.add(row);
                }
            }
        }
        var sony = sonyMetadata(source, tracks);
        return new SourceReport(report, withSonyCaptureTags(metadata(video, container, tracks), sony), sony);
    }

    private static Path archive(Path source, Path directory, SourceReport report) throws IOException, InterruptedException {
        Path data = Files.createTempFile(directory, "camera-packets-", ".xml");
        Path attachment = Files.createTempFile(directory, "camera-archive-", ".zip");
        Path unedited = null;
        boolean complete = false;
        try {
            var tracks = report.metadata().tracks();
            var profile = report.metadata().timedProfile();
            Optional<QuickTimeTimedMetadata> timedMetadata = Optional.empty();
            if (profile.isPresent()) {
                timedMetadata = Optional.of(QuickTimeTimedMetadata.read(source, profile.orElseThrow()));
                unedited = Files.createTempFile(directory, "camera-packets-unedited-", ".xml");
                reportTimedPackets(source, directory, data, unedited);
                QuickTimePacketReports.verify(data, unedited, timedMetadata.orElseThrow());
            } else if (!tracks.isEmpty()) {
                MediaCommands.runToFile(directory, probe(source, "-select_streams", "d", "-show_streams",
                        "-show_packets", "-show_data"), DATA_TIMEOUT, data);
                verifyTrackReport(data, tracks);
            }
            try (var zip = new ZipOutputStream(Files.newOutputStream(attachment))) {
                addEntry(zip, "source-metadata.xml");
                zip.write(report.xml().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                if (report.sony().isPresent()) {
                    report.sony().orElseThrow().addTo(zip);
                }
                if (!tracks.isEmpty()) {
                    addReport(zip, "data-tracks.xml", data);
                }
                if (timedMetadata.isPresent()) {
                    addReport(zip, QuickTimePacketReports.UNEDITED_ENTRY, unedited);
                    timedMetadata.orElseThrow().addTo(zip);
                }
            }
            complete = true;
            return attachment;
        } finally {
            Files.deleteIfExists(data);
            if (unedited != null) {
                Files.deleteIfExists(unedited);
            }
            if (!complete) {
                Files.deleteIfExists(attachment);
            }
        }
    }

    private static void reportTimedPackets(Path source, Path directory, Path presented, Path unedited)
            throws IOException, InterruptedException {
        MediaCommands.runToFile(directory, probe(source, "-select_streams", "d", "-show_streams", "-show_packets",
                "-show_data", "-show_data_hash", "SHA256"), DATA_TIMEOUT, presented);
        MediaCommands.runToFile(directory, probe(source, "-ignore_editlist", "1", "-select_streams", "d", "-show_streams",
                "-show_packets", "-show_data_hash", "SHA256"), DATA_TIMEOUT, unedited);
    }

    private static void addReport(ZipOutputStream zip, String name, Path report) throws IOException, InterruptedException {
        addEntry(zip, name);
        try (var input = Files.newInputStream(report)) {
            byte[] buffer = new byte[64 * 1024];
            for (int length; (length = input.read(buffer)) != -1; ) {
                if (Thread.interrupted()) {
                    throw new InterruptedException("Camera metadata preparation cancelled");
                }
                zip.write(buffer, 0, length);
            }
        }
        zip.closeEntry();
    }

    private static void addEntry(ZipOutputStream zip, String filename) throws IOException {
        var entry = new ZipEntry(filename);
        entry.setTime(0L);
        zip.putNextEntry(entry);
    }

    private static void verifyTrackReport(Path data, List<Row> tracks) throws IOException, InterruptedException {
        var expected = new HashMap<Long, String>();
        for (Row row : tracks) {
            expected.put(row.number("index"), row.field("codec_tag_string"));
        }
        var reported = new HashMap<Long, String>();
        var packetTracks = new HashSet<Long>();
        try (var rows = ProbeRows.cameraPacketReport(data)) {
            for (Row row; (row = rows.next()) != null; ) {
                if (row.name().equals("stream")) {
                    reported.put(row.number("index"), row.field("codec_tag_string"));
                    if (!row.field("extradata_size").isEmpty() && row.number("extradata_size") > 0
                            && row.field("extradata").isBlank()) {
                        throw incompleteArchive();
                    }
                } else {
                    packetTracks.add(row.number("stream_index"));
                    if (row.number("size") > 0 && row.field("data").isBlank()) {
                        throw incompleteArchive();
                    }
                }
            }
        }
        if (!reported.equals(expected) || !packetTracks.equals(expected.keySet())) {
            throw incompleteArchive();
        }
    }

    private static UnsupportedSourceException incompleteArchive() {
        return new UnsupportedSourceException(Reason.CAMERA_METADATA_TRACK, "The camera data report is incomplete.");
    }

    private static List<String> probe(Path source, String... options) {
        var command = new ArrayList<>(List.of("ffprobe", "-v", "error", "-show_optional_fields", "always",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS));
        command.addAll(List.of(options));
        command.addAll(List.of("-of", "xml", "-i", source.toAbsolutePath().toString()));
        return command;
    }

    private static Map<String, String> captureTags(Row row) {
        if (row == null) {
            return Map.of();
        }
        var result = new HashMap<String, String>();
        row.tags().forEach((key, value) -> {
            String lower = key.toLowerCase(Locale.ROOT);
            if (SIGNAL_TOKEN.matcher(key).find() || CAPTURE_SIGNAL.matcher(value.strip()).matches()) {
                result.put(lower, value);
            }
        });
        return Map.copyOf(result);
    }

    private static boolean fitsCadence(Row video, String timecode) {
        if (video == null || !SMPTE_START.matcher(timecode).matches()) {
            return false;
        }
        String[] fraction = video.field("r_frame_rate").split("/", -1);
        if (fraction.length != 2) {
            return false;
        }
        try {
            var cadence = new BigDecimal(fraction[0]).divide(new BigDecimal(fraction[1]), 0, RoundingMode.CEILING);
            return new BigDecimal(timecode.substring(9)).compareTo(cadence) < 0;
        } catch (NumberFormatException | ArithmeticException invalidCadence) {
            return false;
        }
    }

    static Optional<String> tag(Row row, String name) {
        if (row == null) {
            return Optional.empty();
        }
        return row.tags().entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue).filter(value -> !value.isBlank()).findFirst();
    }

    private record SourceReport(String xml, Metadata metadata, Optional<SonyNonRealtimeMetadata> sony) { }
}
