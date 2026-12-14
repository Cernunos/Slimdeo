// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.AudioMode;

import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.read;
import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.sha256;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class SonyAvcPictureTimingIntegrationTest {
    private static final String FFPROBE_CLOCK = "SMPTE 12-1 timecode";
    private static final String MIDNIGHT = "00:00:00:00";
    private static final int FRAMES = 30;
    private static final int TARGET = 95;

    @TempDir
    Path directory;
    private TimedMetadataTestMedia media;

    @BeforeEach
    void createTestMedia() {
        media = new TimedMetadataTestMedia(directory);
    }

    @Test
    void publishesSonyWithEmptyClockAndPreservesItsCameraTrack() throws Exception {
        Path source = source("sony-empty-clock");
        Path destination = directory.resolve("sony-av1.mkv");
        byte[] sourceDigest = sha256(source);
        assertEquals(Collections.nCopies(FRAMES, MIDNIGHT), displayedClocks(source));

        var result = media.converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertTrue(result.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(TARGET)) >= 0);
        assertTrue(Files.size(destination) < Files.size(source));
        assertEquals(media.audioHash(source), media.audioHash(destination));
        assertTrue(displayedClocks(destination).isEmpty());
        assertTrue(FfmpegTrackLayout.read(destination, directory, true).video().tags().keySet()
                .stream().noneMatch("timecode"::equalsIgnoreCase));
        try (var archive = media.readArchive(destination)) {
            String packets = probe(source, "-select_streams", "d", "-show_streams", "-show_packets", "-show_data");
            assertTrue(packets.contains("codec_tag_string=\"rtmd\""), packets);
            assertArrayEquals(packets.getBytes(StandardCharsets.UTF_8), read(archive, "data-tracks.xml"));
        }
        assertArrayEquals(sourceDigest, sha256(source));
    }

    @ParameterizedTest
    @CsvSource({"sony-midnight, 00:00:00:00", "sony-late-clock, 00:00:01:00", "avc-empty-clock, 00:00:00:00"})
    void refusesGenuineClocksAndEmptyClocksWithoutCameraTrack(String fixture, String finalClock) throws Exception {
        Path source = source(fixture);
        Path destination = directory.resolve("unqualified.mkv");
        byte[] sourceDigest = sha256(source);
        var clocks = displayedClocks(source);
        assertEquals(FRAMES, clocks.size());
        assertEquals(Collections.nCopies(FRAMES - 1, MIDNIGHT), clocks.subList(0, FRAMES - 1));
        assertEquals(finalClock, clocks.getLast());

        var failure = assertThrows(UnsupportedSourceException.class,
                () -> media.converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { }));

        assertEquals(Reason.UNSUPPORTED_VIDEO_FRAME_METADATA, failure.reason());
        assertFalse(Files.exists(destination));
        assertArrayEquals(sourceDigest, sha256(source));
    }

    private Path source(String fixture) throws IOException {
        return media.source(fixture + ".mp4.gz.b64", fixture + ".mp4");
    }

    private List<String> displayedClocks(Path source) throws IOException, InterruptedException {
        var clocks = new ArrayList<String>();
        String report = probe(source, "-select_streams", "v:0", "-show_frames", "-show_entries",
                "frame_side_data=side_data_type:frame_tags=timecode");
        try (var rows = new ProbeRows(report, "frame")) {
            for (var frame = rows.next(); frame != null; frame = rows.next()) {
                if (frame.sideData().stream().anyMatch(sideData -> FFPROBE_CLOCK.equals(sideData.get("side_data_type")))) {
                    clocks.add(frame.tags().get("timecode"));
                }
            }
        }
        return clocks;
    }

    private String probe(Path file, String... options) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("ffprobe", "-v", "error", "-show_optional_fields", "always",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS));
        command.addAll(List.of(options));
        command.addAll(List.of("-of", "xml", "-i", file.toString()));
        return MediaCommands.run(directory, command, Duration.ofMinutes(2));
    }
}
