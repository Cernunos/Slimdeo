// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException.Reason;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Preserves camera data that has no native Matroska track as a checked archival attachment. */
final class FfmpegCameraTracks {
    static final String ATTACHMENT_NAME = "slimdeo-camera-data.zip";
    static final String ATTACHMENT_TYPE = "application/zip";
    private static final long MAX_ATTACHMENT_BYTES = 64L * 1024 * 1024;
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
    private static final Set<String> SUPPORTED_TAGS = Set.of("tmcd", "rtmd");

    private FfmpegCameraTracks() {
    }

    record Metadata(List<Row> tracks, Optional<String> timecode, Map<String, String> videoTags,
                    Map<String, String> containerTags) {
        boolean needsArchive(boolean lutApplied) {
            return lutApplied || !tracks.isEmpty();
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
        return "data".equals(row.field("codec_type"))
                && SUPPORTED_TAGS.contains(row.field("codec_tag_string"));
    }

    static boolean knownAttachment(Row row) {
        return "attachment".equals(row.field("codec_type"))
                && tag(row, "filename").equals(Optional.of(ATTACHMENT_NAME))
                && tag(row, "mimetype").equals(Optional.of(ATTACHMENT_TYPE));
    }

    static Metadata metadata(Row video, Row container, List<Row> tracks) throws UnsupportedSourceException {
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
        return new Metadata(List.copyOf(tracks), timecode, captureTags(video), captureTags(container));
    }

    static void addOutputOptions(List<String> command, Path source, Path directory, boolean lutApplied)
            throws IOException, InterruptedException {
        var report = readMetadata(source, directory);
        var metadata = report.metadata();
        metadata.timecode().ifPresent(timecode -> command.addAll(List.of("-metadata:s:v:0", "timecode=" + timecode)));
        if (lutApplied) {
            clearRenderingTags(command, "-metadata:s:v:0", metadata.videoTags().keySet());
            clearRenderingTags(command, "-metadata:g", metadata.containerTags().keySet());
        }
        if (metadata.needsArchive(lutApplied)) {
            Path archive = archive(source, directory, report);
            command.addAll(List.of("-attach", archive.toAbsolutePath().toString(),
                    "-metadata:s:t:0", "filename=" + ATTACHMENT_NAME,
                    "-metadata:s:t:0", "mimetype=" + ATTACHMENT_TYPE));
        }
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

    static String expectedArchiveHash(Path source, Path directory) throws IOException, InterruptedException {
        Path attachment = archive(source, directory, readMetadata(source, directory));
        try (var input = new DigestInputStream(Files.newInputStream(attachment), sha256())) {
            byte[] buffer = new byte[64 * 1024];
            while (input.read(buffer) != -1) {
                if (Thread.interrupted()) {
                    throw new InterruptedException("Camera metadata verification cancelled");
                }
            }
            return "SHA256:" + HexFormat.of().formatHex(input.getMessageDigest().digest());
        } finally {
            Files.deleteIfExists(attachment);
        }
    }

    private static SourceReport readMetadata(Path source, Path directory) throws IOException, InterruptedException {
        String report = MediaCommands.run(directory, probe(source, "-show_entries",
                "stream=index,codec_type,codec_tag_string,pix_fmt,color_range,color_space,color_transfer,color_primaries,r_frame_rate"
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
        return new SourceReport(report, metadata(video, container, tracks));
    }

    private static Path archive(Path source, Path directory, SourceReport report) throws IOException, InterruptedException {
        Path data = Files.createTempFile(directory, "camera-packets-", ".xml");
        Path attachment = Files.createTempFile(directory, "camera-archive-", ".zip");
        boolean complete = false;
        try {
            var tracks = report.metadata().tracks();
            if (!tracks.isEmpty()) {
                MediaCommands.runToFile(directory, probe(source, "-select_streams", "d", "-show_streams",
                        "-show_packets", "-show_data"), DATA_TIMEOUT, data);
                verifyTrackReport(data, tracks);
            }
            try (var zip = new ZipOutputStream(Files.newOutputStream(attachment))) {
                addEntry(zip, "source-metadata.xml");
                zip.write(report.xml().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                if (!tracks.isEmpty()) {
                    addEntry(zip, "data-tracks.xml");
                    try (var input = Files.newInputStream(data)) {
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
            }
            if (Files.size(attachment) > MAX_ATTACHMENT_BYTES) {
                throw new UnsupportedSourceException(Reason.CAMERA_METADATA_TRACK,
                        "The compressed camera metadata exceeds the Matroska attachment limit.");
            }
            complete = true;
            return attachment;
        } finally {
            Files.deleteIfExists(data);
            if (!complete) {
                Files.deleteIfExists(attachment);
            }
        }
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
        try (var rows = new ProbeRows(data, "stream", "packet")) {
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

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is required by Java", unavailable);
        }
    }

    private record SourceReport(String xml, Metadata metadata) { }
}
