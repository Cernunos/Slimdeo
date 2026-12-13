// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.infrastructure.ffprobe.FfprobeDiscovery;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.ffmpeg.QuickTimeVariableTestMedia.Variant;

import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.sha256;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class QuickTimeVariableIntegrationTest {
    private static final BigDecimal TOLERANCE = new BigDecimal("0.001");
    private static final BigDecimal TERMINAL_DURATION = new BigDecimal("0.060");
    @TempDir
    Path directory;
    private TimedMetadataTestMedia media;
    private QuickTimeDisplayTestMedia display;
    private QuickTimeVariableTestMedia timeline;

    @BeforeEach
    void initializeTestMedia() {
        media = new TimedMetadataTestMedia(directory);
        display = new QuickTimeDisplayTestMedia(directory);
        timeline = new QuickTimeVariableTestMedia(directory);
    }

    @Test
    void restoresTheTerminalDurationLostByMp4AndPublishesTheCompleteVariableTimeline() throws Exception {
        Path source = timeline.source("durées filmées.mov", Variant.VARIABLE);
        byte[] sourceDigest = sha256(source);
        assertMp4LosesTerminalDuration(source);
        var files = new LocalBatchFiles();
        var request = new BatchRequest(List.of(source), List.of(), Optional.empty(), false, "-av1").withContentSearch(true);
        var plan = new PlanAv1Batch(files, new FfprobeDiscovery()).plan(request);
        var entry = plan.entries().getFirst();
        var converter = media.converter();
        assertTrue(entry.ready(), entry::toString);
        var analysis = new AnalyzeAv1Batch(converter, files).analyze(plan, 95, AudioMode.AUTO, ignored -> { }).getFirst();
        assertTrue(analysis.error().isEmpty(), analysis::toString);
        assertTrue(analysis.analysis().orElseThrow().reachesSampleTarget(), analysis::toString);
        Path output = entry.destination().orElseThrow();
        assertFalse(Files.exists(output));

        var result = converter.convert(source, output, 95, AudioMode.AUTO, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertTrue(Files.size(output) < Files.size(source));
        assertEquals(Optional.of("flac"), result.outputAudioCodec());
        display.assertGeometryAndTimestamps(source, output);
        timeline.assertPacketTimes(source, output);
        assertEquals(0, TERMINAL_DURATION.compareTo(timeline.packets(output).getLast().duration()));
        assertMediaProof(source, output, result);
        assertRefusesDriftAtEndOfLastImage(source, output);
        assertRefusesShiftFromCameraClock(source, output);
        assertArrayEquals(sourceDigest, sha256(source));
        assertNoWorkspace();
    }

    private void assertMp4LosesTerminalDuration(Path source) throws Exception {
        Path intermediate = directory.resolve("raster sans correction.mp4");
        media.ffmpeg("-xerror", "-copyts", "-start_at_zero", "-apply_cropping", "codec", "-noautorotate", "-i", source.toString(),
                "-map", "0:V:0", "-an", "-map_chapters", "-1", "-map_metadata", "-1", "-fps_mode", "passthrough",
                "-enc_time_base:v", "demux", "-c:v", "libsvtav1", "-preset", "8", "-svtav1-params", "lp=4", "-crf", "38",
                "-vf", "scale=in_range=pc:out_range=pc,format=yuv420p", "-pix_fmt", "+yuv420p", "-color_range", "pc",
                "-f", "mp4", intermediate.toString());
        var terminal = timeline.packets(source).getLast();
        var lost = timeline.packets(intermediate).getLast();
        assertEquals(0, TERMINAL_DURATION.compareTo(terminal.duration()));
        assertEquals(0, terminal.start().compareTo(lost.start()));
        assertTrue(terminal.duration().subtract(lost.duration()).compareTo(TOLERANCE) > 0, lost::toString);
    }

    private void assertMediaProof(Path source, Path candidate, Av1ConversionResult result) throws Exception {
        try (var archive = media.readArchive(candidate)) {
            media.assertArchive(source, archive, "source-quicktime-moov.movbox");
        }
        assertEquals(media.audioHash(source, "-af", "atrim=end_sample=52920"), media.audioHash(candidate));
        assertTrue(timeline.audioOffset(source).subtract(timeline.audioOffset(candidate)).abs().compareTo(TOLERANCE) <= 0);
        var raster = display.vmaf(source, candidate, false);
        var presented = display.vmaf(source, candidate, true);
        var lower = raster.min(presented);
        assertTrue(lower.compareTo(BigDecimal.valueOf(95)) >= 0, () -> raster + " / " + presented);
        assertTrue(result.vmafScore().orElseThrow().subtract(lower).abs().compareTo(new BigDecimal("0.02")) <= 0, result::toString);
    }

    private void assertRefusesDriftAtEndOfLastImage(Path source, Path output) throws Exception {
        Path changed = directory.resolve("fin déplacée.mkv");
        media.ffmpeg("-copyts", "-i", output.toString(), "-map", "0", "-c", "copy", "-bsf:v",
                "setts=pts=PTS+eq(N\\,23):dts=DTS+eq(N\\,23):duration=if(eq(N\\,23)\\,61\\,DURATION)", changed.toString());
        var lastSource = timeline.packets(source).getLast();
        var lastChanged = timeline.packets(changed).getLast();
        assertEquals(0, TOLERANCE.compareTo(lastChanged.start().subtract(lastSource.start())));
        assertEquals(0, TOLERANCE.compareTo(lastChanged.duration().subtract(lastSource.duration())));
        assertTrue(lastChanged.end().subtract(lastSource.end()).compareTo(TOLERANCE) > 0);
        var rejected = new FfmpegAv1Verifier().verify(source, changed,
                Files.createDirectory(directory.resolve("controle de la fin")), AudioMode.AUTO);
        assertEquals(CheckResult.FAILED, rejected.mediaChecks().get(MediaCheck.TIMELINE));
        assertTrue(rejected.measurement().isEmpty());
    }

    private void assertRefusesShiftFromCameraClock(Path source, Path output) throws Exception {
        Path changed = directory.resolve("origine décalée.mkv");
        media.ffmpeg("-copyts", "-itsoffset", "0.003", "-i", output.toString(), "-map", "0", "-c", "copy",
                "-avoid_negative_ts", "disabled", changed.toString());
        var sourceStart = timeline.packets(source).getFirst().start();
        var candidateStart = timeline.packets(changed).getFirst().start();
        assertTrue(candidateStart.subtract(sourceStart).abs().compareTo(TOLERANCE) > 0);

        var rejected = new FfmpegAv1Verifier().verify(source, changed,
                Files.createDirectory(directory.resolve("controle du départ")), AudioMode.AUTO);
        assertEquals(CheckResult.FAILED, rejected.mediaChecks().get(MediaCheck.TIMELINE));
        assertTrue(rejected.measurement().isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"DUPLICATE_TIMESTAMPS, QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS",
            "GAP_IN_PRESENTATION, QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS", "MISSING_LAST_DURATION, QUICKTIME_VIDEO_TIMELINE_DURATION"})
    void refusesUnsafeVariableTimelines(Variant variant, String expected) throws Exception {
        Path source = timeline.source("durées douteuses.mov", variant);
        byte[] sourceDigest = sha256(source);
        Path destination = directory.resolve("refusée.mkv");
        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> media.converter().convert(source, destination, 95, AudioMode.AUTO, ignored -> { }));
        assertEquals(expected, refusal.reason().name(), refusal::toString);
        assertFalse(Files.exists(destination));
        assertArrayEquals(sourceDigest, sha256(source));
        assertNoWorkspace();
    }

    @Test
    void retainsAnOccupiedDestinationAndRefusesATruncatedVariableMovie() throws Exception {
        Path source = timeline.source("chronologie et empreinte.mov", Variant.VARIABLE);
        byte[] sourceDigest = sha256(source);
        Path occupied = Files.writeString(directory.resolve("occupée.mkv"), "Destination to preserve");
        byte[] occupiedDigest = sha256(occupied);
        Path truncated = directory.resolve("tronquée.mov");
        byte[] whole = Files.readAllBytes(source);
        Files.write(truncated, Arrays.copyOf(whole, whole.length - 200));
        byte[] truncatedDigest = sha256(truncated);
        Path destination = directory.resolve("tronquée.mkv");
        var converter = media.converter();

        assertThrows(FileAlreadyExistsException.class,
                () -> converter.convert(source, occupied, 95, AudioMode.AUTO, ignored -> { }));
        assertThrows(IOException.class, () -> converter.convert(truncated, destination, 95, AudioMode.AUTO, ignored -> { }));

        assertFalse(Files.exists(destination));
        assertArrayEquals(sourceDigest, sha256(source));
        assertArrayEquals(occupiedDigest, sha256(occupied));
        assertArrayEquals(truncatedDigest, sha256(truncated));
        assertNoWorkspace();
    }

    private void assertNoWorkspace() throws IOException {
        try (var entries = Files.list(directory)) {
            assertTrue(entries.noneMatch(path -> path.getFileName().toString().startsWith(".slimdeo-")));
        }
        Path records = directory.resolve("state/workspaces");
        if (Files.isDirectory(records)) {
            try (var entries = Files.list(records)) {
                assertTrue(entries.noneMatch(path -> path.getFileName().toString().endsWith(".properties")));
            }
        }
    }
}
