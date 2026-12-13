// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.indexOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class QuickTimeDisplayTestMedia {
    private static final String PICTURE = "stream=width,height,time_base,color_range,color_space,color_transfer,color_primaries:"
            + "stream_side_data=side_data_type,crop_left,crop_right,crop_top,crop_bottom,rotation";
    private static final Duration TIMEOUT = Duration.ofMinutes(2);
    private static final String CROP_AND_ROTATE = "crop=1308:980:66:50:exact=1,transpose=clock";
    private static final String SIGNAL = "scale=in_range=pc:out_range=pc,format=yuv420p";
    private final Path directory;
    private final TimedMetadataTestMedia media;

    QuickTimeDisplayTestMedia(Path directory) {
        this.directory = directory;
        media = new TimedMetadataTestMedia(directory);
    }

    Path source(String name) throws IOException {
        Path output = directory.resolve(name);
        try (var fixture = getClass().getResourceAsStream("/media/quicktime-cropped-rotated.mov.gz.b64")) {
            assertNotNull(fixture);
            try (var input = new GZIPInputStream(Base64.getMimeDecoder().wrap(fixture))) {
                Files.copy(input, output, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        return output;
    }

    void assertGeometryAndTimestamps(Path source, Path candidate) throws Exception {
        var original = picture(source);
        var converted = picture(candidate);
        var attributes = List.of("width", "height", "color_range", "color_space", "color_transfer", "color_primaries");
        assertEquals(List.of("1440", "1080", "pc", "smpte170m", "bt709", "smpte432"),
                attributes.stream().map(converted::field).toList());
        assertEquals(attributes.stream().map(original::field).toList(), attributes.stream().map(converted::field).toList());
        assertEquals(Set.copyOf(original.sideData()), Set.copyOf(converted.sideData()));
        assertEquals("980x1308", displayedDimensions(source));
        assertEquals("980x1308", displayedDimensions(candidate));
        assertTimestamps(source, original, candidate, converted);
    }

    private ProbeRows.Row picture(Path input) throws Exception {
        try (var rows = new ProbeRows(probe(input, "-show_streams", PICTURE), "stream")) {
            return rows.next();
        }
    }

    private String probe(Path path, String operation, String fields) throws Exception {
        return MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-select_streams", "v:0",
                operation, "-show_entries", fields, "-of", "xml", "-i", path.toString()), TIMEOUT);
    }

    private String displayedDimensions(Path input) throws Exception {
        String prefix = "#dimensions 0: ";
        return media.ffmpeg("-i", input.toString(), "-map", "0:v:0", "-frames:v", "1",
                        "-c:v", "rawvideo", "-f", "framemd5", "-")
                .lines().filter(line -> line.startsWith(prefix)).findFirst().orElseThrow().substring(prefix.length());
    }

    private void assertTimestamps(Path source, ProbeRows.Row inputTrack, Path candidate, ProbeRows.Row outputTrack)
            throws Exception {
        var before = frames(source, FfmpegTimestamps.timeBase(inputTrack));
        var after = frames(candidate, FfmpegTimestamps.timeBase(outputTrack));
        assertEquals(24, before.size());
        assertEquals(before.size(), after.size());
        BigDecimal tolerance = new BigDecimal("0.001");
        for (int index = 0; index < before.size(); index++) {
            var left = before.get(index);
            var right = after.get(index);
            assertWithin(tolerance, left.start().subtract(before.getFirst().start()),
                    right.start().subtract(after.getFirst().start()));
            assertWithin(tolerance, left.duration(), right.duration());
        }
        assertWithin(tolerance, before.getLast().end().subtract(before.getFirst().start()),
                after.getLast().end().subtract(after.getFirst().start()));
    }

    private List<Frame> frames(Path path, BigDecimal tick) throws Exception {
        var result = new ArrayList<Frame>();
        try (var rows = new ProbeRows(probe(path, "-show_frames", "frame=pts,duration"), "frame")) {
            for (var row = rows.next(); row != null; row = rows.next()) {
                result.add(new Frame(FfmpegTimestamps.time(row.number("pts"), tick), FfmpegTimestamps.time(row.duration(), tick)));
            }
        }
        return result;
    }

    private static void assertWithin(BigDecimal tolerance, BigDecimal expected, BigDecimal actual) {
        assertTrue(expected.subtract(actual).abs().compareTo(tolerance) <= 0, () -> expected + " differs from " + actual);
    }

    BigDecimal vmaf(Path source, Path candidate, boolean display) throws Exception {
        String filters = SIGNAL + (display ? "," + CROP_AND_ROTATE : "");
        Path log = Files.createTempFile(directory, "independent-measurement-", ".xml");
        String graph = "[0:v]" + filters + ",settb=1/25,setpts=N[dist];"
                + "[1:v]" + filters + ",settb=1/25,setpts=N[ref];"
                + "[dist][ref]libvmaf=model=version=vmaf_v0.6.1:n_subsample=1:shortest=1:repeatlast=0:n_threads=2"
                + ":log_fmt=xml:log_path=" + log.getFileName();
        media.ffmpeg("-xerror", "-filter_complex_threads", "1", "-apply_cropping", "codec", "-noautorotate", "-i",
                candidate.toString(), "-apply_cropping", "codec", "-noautorotate", "-i", source.toString(),
                "-lavfi", graph, "-an", "-fps_mode", "passthrough", "-f", "null", "-");
        var report = VmafScorer.read(log, Coverage.FULL_FILE, Optional.empty());
        assertEquals(24, report.frameCount());
        Files.delete(log);
        return report.measurement().score();
    }

    void replaceMatrixCoefficient(Path source, int value) throws IOException {
        byte[] bytes = Files.readAllBytes(source);
        int header = indexOf(bytes, "tkhd", 0) + Integer.BYTES;
        ByteBuffer.wrap(bytes).putInt(header + 44, value);
        Files.write(source, bytes);
    }

    void replaceCleanApertureWidth(Path source, int value) throws IOException {
        byte[] bytes = Files.readAllBytes(source);
        int aperture = indexOf(bytes, "clap", 0) + Integer.BYTES;
        int trackAperture = indexOf(bytes, "clef", 0) + 2 * Integer.BYTES;
        ByteBuffer.wrap(bytes).putInt(aperture, value).putInt(trackAperture, value << 16);
        Files.write(source, bytes);
    }

    void changeTwoImageDurations(Path source, int delta) throws IOException {
        byte[] original = Files.readAllBytes(source);
        var atoms = List.of("moov", "trak", "mdia", "minf", "stbl", "stts");
        var locations = new ArrayList<Integer>();
        int start = 0;
        for (String atom : atoms) {
            int position = indexOf(original, atom, start) - Integer.BYTES;
            locations.add(position);
            start = position + 2 * Integer.BYTES;
        }
        int stts = locations.getLast();
        var initial = ByteBuffer.wrap(original);
        assertEquals(24, initial.getInt(stts));
        assertEquals(1, initial.getInt(stts + 12));
        assertEquals(30, initial.getInt(stts + 20));
        int count = initial.getInt(stts + 16);
        var patched = ByteBuffer.allocate(original.length + 16);
        patched.put(original, 0, stts + 12);
        patched.putInt(3).putInt(1).putInt(30 + delta).putInt(1).putInt(30 - delta).putInt(count - 2).putInt(30);
        patched.put(original, stts + 24, original.length - stts - 24);
        for (int position : locations) {
            patched.putInt(position, initial.getInt(position) + 16);
        }
        Files.write(source, patched.array());
    }

    private record Frame(BigDecimal start, BigDecimal duration) {
        BigDecimal end() {
            return start.add(duration);
        }
    }
}
