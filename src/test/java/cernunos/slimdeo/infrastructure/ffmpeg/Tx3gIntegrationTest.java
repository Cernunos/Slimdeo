// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.ffprobe.FfprobeDiscovery;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;

import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.time;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.timeBase;
import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.indexOf;
import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.sha256;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class Tx3gIntegrationTest {
    private static final int TARGET = 95;
    private static final Duration TIMEOUT = Duration.ofMinutes(2);
    private static final List<Cue> EXPECTED_CUES = List.of(
            new Cue(93, 112, "Été à l’écran.\nDeuxième ligne."),
            new Cue(441, 155, "Où sont déjà les clés ?"),
            new Cue(903, 214, "Un autre plan — silence."),
            new Cue(1503, 186, "Cœur et lumière."),
            new Cue(2149, 188, "À bientôt !"));

    @TempDir
    Path directory;
    private TimedMetadataTestMedia media;

    @BeforeEach
    void createTestMedia() {
        media = new TimedMetadataTestMedia(directory);
    }

    @Test
    void previewsAnalyzesAndPublishesFiveNativeUtf8CuesWithTheirOriginalTiming() throws Exception {
        Path source = source("source.mp4");
        byte[] sourceDigest = sha256(source);
        assertEquals(120, milliseconds(firstVideoFrame(source)));
        var files = new LocalBatchFiles();
        var request = new BatchRequest(List.of(source), List.of(), Optional.empty(), false, "-av1")
                .withContentSearch(true);
        var entryPlan = new PlanAv1Batch(files, new FfprobeDiscovery()).plan(request);
        var entry = entryPlan.entries().getFirst();
        var converter = media.converter();
        assertTrue(entry.ready(), entry::toString);

        var estimate = new AnalyzeAv1Batch(converter, files).analyze(entryPlan, TARGET, AudioMode.AUTO, ignored -> { }).getFirst();
        Path destination = entry.destination().orElseThrow();
        assertTrue(estimate.error().isEmpty(), estimate::toString);
        assertTrue(estimate.analysis().orElseThrow().reachesSampleTarget(), estimate::toString);
        assertFalse(Files.exists(destination));

        var result = converter.convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertTrue(Files.size(destination) < Files.size(source));
        assertEquals(Optional.of("flac"), result.outputAudioCodec());
        assertArrayEquals(sourceDigest, sha256(source));
        assertEquals(media.audioHash(source, "-af", "atrim=end_sample=115200"), media.audioHash(destination));
        assertCues(source, destination);
        var verified = new FfmpegAv1Verifier().verify(source, destination, proofDirectory(), AudioMode.AUTO);
        assertEquals(PublicationDecision.ELIGIBLE, PublicationPolicy.assess(QualityTarget.VMAF_95, verified));
        assertEquals(Coverage.FULL_FILE, verified.measurement().orElseThrow().coverage());
        assertEquals(60, verified.measurement().orElseThrow().frameCount().orElseThrow());
    }

    @ParameterizedTest(name = "unsupported override {0}")
    @ValueSource(strings = {"styl", "tbox", "href"})
    void refusesStylingPositionAndHyperlinkOverrides(String override) throws Exception {
        Path source = media.source("tx3g-styled.mp4.b64", override + ".mp4");
        byte[] original = Files.readAllBytes(source);
        int atom = indexOf(original, "styl", 0);
        System.arraycopy(override.getBytes(StandardCharsets.US_ASCII), 0, original, atom, 4);
        Files.write(source, original);

        assertUnqualified(source);
    }

    @Test
    void refusesATextLengthLargerThanThePacket() throws Exception {
        Path source = source("truncated-text.mp4");
        String packetReport = ffprobe(source, "-select_streams", "s:0", "-show_entries", "packet=size,pos");
        long offset;
        try (var rows = new ProbeRows(packetReport, "packet")) {
            var sample = rows.next();
            while (sample != null && sample.number("size") == 2) {
                sample = rows.next();
            }
            if (sample == null) {
                throw new AssertionError("Expected a non-empty tx3g sample");
            }
            offset = sample.number("pos");
        }
        byte[] bytes = Files.readAllBytes(source);
        ByteBuffer.wrap(bytes).putShort(Math.toIntExact(offset), (short) 0xffff);
        Files.write(source, bytes);

        assertUnqualified(source);
    }

    @Test
    void refusesTwoTimedTextTracksWithoutPublishing() throws Exception {
        Path single = source("single.mp4");
        Path multiple = directory.resolve("multiple.mp4");
        media.ffmpeg("-i", single.toString(), "-map", "0:v:0", "-map", "0:a:0", "-map", "0:s:0", "-map", "0:s:0",
                "-c", "copy", multiple.toString());

        assertUnqualified(multiple);
    }

    @Test
    void refusesTruncatedMovieWithoutPublishing() throws Exception {
        Path source = source("truncated.mp4");
        byte[] full = Files.readAllBytes(source);
        Files.write(source, Arrays.copyOf(full, full.length - 200));
        byte[] digest = sha256(source);
        Path destination = directory.resolve("truncated.mkv");
        assertThrows(IOException.class, () -> media.converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { }));
        assertFalse(Files.exists(destination));
        assertArrayEquals(digest, sha256(source));
    }

    @Test
    void protectsTheOriginalAndAnOccupiedDestination() throws Exception {
        Path source = source("occupied.mp4");
        byte[] digest = sha256(source);
        Path destination = Files.writeString(directory.resolve("occupied.mkv"), "Destination to preserve");
        byte[] destinationDigest = sha256(destination);
        assertThrows(FileAlreadyExistsException.class,
                () -> media.converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { }));
        assertArrayEquals(destinationDigest, sha256(destination));
        assertArrayEquals(digest, sha256(source));
    }

    @Test
    void cancellationAtVerificationLeavesTheOriginalAndNoDestination() throws Exception {
        Path source = source("cancel.mp4");
        byte[] digest = sha256(source);
        Path destination = directory.resolve("cancel.mkv");
        try {
            assertThrows(InterruptedException.class,
                    () -> media.converter().convert(source, destination, TARGET, AudioMode.AUTO, stage -> {
                        if (stage == ConversionStage.VERIFYING) {
                            Thread.currentThread().interrupt();
                        }
                    }));
        } finally {
            Thread.interrupted();
        }
        assertFalse(Files.exists(destination));
        assertArrayEquals(digest, sha256(source));
    }

    @Test
    void rejectsACandidateWithAlteredTextBeforeScoring() throws Exception {
        Path source = source("changed-source.mp4");
        byte[] digest = sha256(source);
        Path candidate = publishedCandidate(source);
        byte[] changed = Files.readAllBytes(candidate);
        changed[indexOf(changed, "ligne.", 0)] = 'v';
        Files.write(candidate, changed);

        var verified = new FfmpegAv1Verifier().verify(source, candidate, proofDirectory(), AudioMode.AUTO);

        assertTrue(verified.measurement().isEmpty());
        assertNotEquals(PublicationDecision.ELIGIBLE, PublicationPolicy.assess(QualityTarget.VMAF_95, verified));
        assertArrayEquals(digest, sha256(source));
    }

    @Test
    void refusesANoGainCandidateWithIntactTextAndIntegralQuality() throws Exception {
        Path source = source("equal-size.mp4");
        byte[] digest = sha256(source);
        Path candidate = publishedCandidate(source);
        int padding = Math.toIntExact(Files.size(source) - Files.size(candidate)) - 4;
        assertTrue(padding > 0 && padding < 0x1fffff);
        // A trailing Matroska Void enlarges the candidate without changing any track.
        byte[] voidElement = {(byte) 0xec, (byte) (0x20 | (padding >> 16)), (byte) (padding >> 8), (byte) padding};
        try (var output = Files.newOutputStream(candidate, StandardOpenOption.APPEND)) {
            output.write(voidElement);
            output.write(new byte[padding]);
        }
        assertEquals(Files.size(source), Files.size(candidate));

        var evidence = new FfmpegAv1Verifier().verify(source, candidate, proofDirectory(), AudioMode.AUTO);

        assertEquals(PublicationDecision.NO_SIZE_GAIN, PublicationPolicy.assess(QualityTarget.VMAF_95, evidence));
        assertEquals(Coverage.FULL_FILE, evidence.measurement().orElseThrow().coverage());
        assertArrayEquals(digest, sha256(source));
    }

    private Path publishedCandidate(Path source) throws IOException, InterruptedException {
        Path candidate = directory.resolve("candidate.mkv");
        var result = media.converter().convert(source, candidate, TARGET, AudioMode.AUTO, ignored -> { });
        assertTrue(result.published(), result::toString);
        return candidate;
    }

    private void assertUnqualified(Path source) throws Exception {
        byte[] digest = sha256(source);
        Path destination = source.resolveSibling(source.getFileName() + ".mkv");
        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> media.converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { }));
        assertEquals(UnsupportedSourceException.Reason.ADDITIONAL_TRACK, refusal.reason());
        assertEquals("tx3g", refusal.detectedTrack().orElseThrow().tag());
        assertFalse(Files.exists(destination));
        assertArrayEquals(digest, sha256(source));
    }

    private void assertCues(Path source, Path candidate) throws Exception {
        ProbeRows.Row originalTrack = subtitleTrack(source);
        ProbeRows.Row outputTrack = subtitleTrack(candidate);
        assertEquals("mov_text", originalTrack.field("codec_name"));
        assertEquals("tx3g", originalTrack.field("codec_tag_string"));
        assertEquals("subrip", outputTrack.field("codec_name"));
        assertTrue(indexOf(Files.readAllBytes(candidate), "S_TEXT/UTF8", 0) > 0);
        assertEquals("fra", originalTrack.tags().get("language"));
        assertEquals(originalTrack.tags().get("language"), outputTrack.tags().get("language"));
        for (String disposition : List.of("default", "forced")) {
            assertEquals("1", originalTrack.disposition().get(disposition));
            assertEquals(originalTrack.disposition().get(disposition), outputTrack.disposition().get(disposition));
        }
        String report = ffprobe(candidate, "-select_streams", "s:0", "-show_data_hash", "SHA256", "-show_entries",
                "packet=pts,duration,data_hash");
        BigDecimal videoOrigin = firstVideoFrame(candidate);
        var subtitleClock = timeBase(outputTrack);
        try (var packets = new ProbeRows(report, "packet")) {
            for (Cue expected : EXPECTED_CUES) {
                var sample = packets.next();
                assertNotNull(sample, expected::toString);
                assertEquals(expected.start(), milliseconds(time(sample.number("pts"), subtitleClock).subtract(videoOrigin)));
                assertEquals(expected.duration(), milliseconds(time(sample.number("duration"), subtitleClock)));
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(expected.text().getBytes(StandardCharsets.UTF_8));
                assertEquals("SHA256:" + HexFormat.of().formatHex(hash), sample.field("data_hash"));
            }
            assertNull(packets.next(), "The output has an additional subtitle cue");
        }
    }

    private ProbeRows.Row subtitleTrack(Path input) throws IOException, InterruptedException {
        return singleRow(ffprobe(input, "-select_streams", "s", "-show_entries",
                "stream=codec_name,codec_tag_string,time_base:stream_disposition:stream_tags=language"), "stream");
    }

    private BigDecimal firstVideoFrame(Path input) throws IOException, InterruptedException {
        var track = singleRow(ffprobe(input, "-select_streams", "V:0", "-show_entries", "stream=time_base"), "stream");
        try (var frames = new ProbeRows(ffprobe(input, "-select_streams", "V:0", "-show_entries", "frame=pts"), "frame")) {
            var first = frames.next();
            if (first == null) {
                throw new AssertionError("The fixture video could not be decoded");
            }
            return time(first.number("pts"), timeBase(track));
        }
    }

    private static ProbeRows.Row singleRow(String report, String name) throws IOException, InterruptedException {
        try (var rows = new ProbeRows(report, name)) {
            var row = rows.next();
            if (row == null || rows.next() != null) {
                throw new AssertionError("Expected exactly one " + name);
            }
            return row;
        }
    }

    private String ffprobe(Path input, String... options) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("ffprobe", "-v", "error"));
        command.addAll(List.of(options));
        command.addAll(List.of("-of", "xml", "-i", input.toString()));
        return MediaCommands.run(directory, command, TIMEOUT);
    }

    private Path source(String name) throws IOException {
        return media.source("tx3g-plain.mp4.b64", name);
    }

    private Path proofDirectory() throws IOException {
        return Files.createDirectory(directory.resolve("proof"));
    }

    private static long milliseconds(BigDecimal seconds) {
        return seconds.movePointRight(3).longValueExact();
    }

    private record Cue(long start, long duration, String text) { }
}
