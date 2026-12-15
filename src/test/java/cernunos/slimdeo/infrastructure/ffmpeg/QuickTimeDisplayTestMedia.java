// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.indexOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class QuickTimeDisplayTestMedia {
    private static final String PICTURE = "stream=width,height,time_base,color_range,color_space,color_transfer,color_primaries:"
            + "stream_side_data=side_data_type,crop_left,crop_right,crop_top,crop_bottom,rotation";
    private static final Duration TIMEOUT = Duration.ofMinutes(2);
    private static final String SIGNAL = "scale=in_range=pc:out_range=pc,format=yuv420p";
    private final Path directory;
    private final TimedMetadataTestMedia media;

    QuickTimeDisplayTestMedia(Path directory) {
        this.directory = directory;
        media = new TimedMetadataTestMedia(directory);
    }

    Path source(String name) throws IOException {
        return source(name, "quicktime-cropped-rotated.mov.gz.b64");
    }

    Path source(String name, String resource) throws IOException {
        return media.source(resource, name);
    }

    void assertGeometryAndTimestamps(Path source, Path candidate) throws Exception {
        assertGeometryAndTimestamps(source, candidate, 24);
    }

    void assertGeometryAndTimestamps(Path source, Path candidate, int frameCount) throws Exception {
        var original = picture(source);
        var converted = picture(candidate);
        var attributes = List.of("color_range", "color_space", "color_transfer", "color_primaries");
        assertEquals("1440", original.field("width"));
        assertEquals("1080", original.field("height"));
        assertEquals("980", converted.field("width"));
        assertEquals("1308", converted.field("height"));
        assertEquals(attributes.stream().map(original::field).toList(), attributes.stream().map(converted::field).toList());
        assertTrue(converted.sideData().isEmpty());
        assertTrue(decodedFrame(source, "-autorotate").contains("#dimensions 0: 980x1308"));
        var stored = decodedFrame(candidate, "-noautorotate");
        assertTrue(stored.contains("#dimensions 0: 980x1308"));
        assertEquals(stored, decodedFrame(candidate, "-autorotate"));
        assertTimestamps(source, original, candidate, converted, frameCount);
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

    private String decodedFrame(Path input, String rotationOption) throws Exception {
        return media.ffmpeg(rotationOption, "-i", input.toString(), "-map", "0:v:0", "-frames:v", "1",
                "-c:v", "rawvideo", "-f", "framemd5", "-");
    }

    void assertTimestamps(Path source, ProbeRows.Row inputTrack, Path candidate, ProbeRows.Row outputTrack, int frameCount)
            throws Exception {
        assertTimestamps(source, inputTrack, candidate, outputTrack, frameCount, false);
    }

    void assertPresentationIntervals(Path source, ProbeRows.Row inputTrack, Path candidate, ProbeRows.Row outputTrack,
                                     int frameCount) throws Exception {
        assertTimestamps(source, inputTrack, candidate, outputTrack, frameCount, true);
    }

    private void assertTimestamps(Path source, ProbeRows.Row inputTrack, Path candidate, ProbeRows.Row outputTrack,
                                  int frameCount, boolean proveInternalEndsByNextStart) throws Exception {
        var before = frames(source, FfmpegTimestamps.timeBase(inputTrack));
        var after = frames(candidate, FfmpegTimestamps.timeBase(outputTrack));
        assertEquals(frameCount, before.size());
        assertEquals(before.size(), after.size());
        BigDecimal tolerance = new BigDecimal("0.001");
        for (int index = 0; index < before.size(); index++) {
            var left = before.get(index);
            var right = after.get(index);
            assertWithin(tolerance, left.start().subtract(before.getFirst().start()),
                    right.start().subtract(after.getFirst().start()));
            if (proveInternalEndsByNextStart && index + 1 < frameCount) {
                // The MKV block duration and its next presentation timestamp are rounded separately.
                var next = after.get(index + 1).start();
                assertWithin(tolerance, next, right.end());
                assertWithin(tolerance, left.duration(), next.subtract(right.start()));
            } else {
                assertWithin(tolerance, left.duration(), right.duration());
            }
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

    BigDecimal vmaf(Path source, Path candidate, int frameCount) throws Exception {
        return vmaf(source, candidate, frameCount, SIGNAL);
    }

    BigDecimal vmaf(Path source, Path candidate, int frameCount, String normalization) throws Exception {
        Path log = Files.createTempFile(directory, "independent-measurement-", ".xml");
        String prefix = normalization.isEmpty() ? "" : normalization + ",";
        String graph = "[0:v]" + prefix + "settb=1/25,setpts=N[dist];"
                + "[1:v]" + prefix + "settb=1/25,setpts=N[ref];"
                + "[dist][ref]libvmaf=model=version=vmaf_v0.6.1:n_subsample=1:shortest=1:repeatlast=0:n_threads=2"
                + ":log_fmt=xml:log_path=" + log.getFileName();
        media.ffmpeg("-xerror", "-filter_complex_threads", "1", "-noautorotate", "-i",
                candidate.toString(), "-autorotate", "-i", source.toString(),
                "-lavfi", graph, "-an", "-fps_mode", "passthrough", "-f", "null", "-");
        var report = VmafScorer.read(log, Coverage.FULL_FILE, Optional.empty());
        assertEquals(frameCount, report.frameCount());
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

    private record Frame(BigDecimal start, BigDecimal duration) {
        BigDecimal end() {
            return start.add(duration);
        }
    }
}
