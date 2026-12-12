// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffprobe;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import io.github.cernunos.slimdeo.application.VideoContentProbe.Observation;
import io.github.cernunos.slimdeo.application.VideoContentProbe.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FfprobeDiscoveryTest {
    @TempDir
    Path directory;

    private final FfprobeDiscovery probe = new FfprobeDiscovery();

    @Test
    void textAndPlaylistsWithMediaNamesDoNotStartAProcess() throws Exception {
        for (String text : List.of("plain text", "#EXTM3U\nmovie.mp4\n", "ffconcat version 1.0\nfile movie.mp4\n")) {
            Path file = Files.writeString(directory.resolve("vidéo.mp4"), text);
            assertEquals(new Observation(Result.UNRECOGNIZED, false), probe.probe(file));
        }
        assertEquals(new Observation(Result.UNREADABLE, false), probe.probe(directory.resolve("absente.mp4")));
        assertEquals(new Observation(Result.UNREADABLE, false), probe.probe(directory));
    }

    @Test
    void interruptedDiscoveryDoesNotReadOrStartAProcess() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> probe.probe(directory.resolve("absente.mp4")));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void explicitPathCannotReadThroughALinkedAncestor() throws Exception {
        Path outside = Files.createDirectory(directory.resolve("outside"));
        Path linked = Files.createSymbolicLink(directory.resolve("linked"), outside);
        Files.writeString(outside.resolve("vidéo.avi"), "RIFF0000AVI ", StandardCharsets.US_ASCII);

        assertEquals(new Observation(Result.UNREADABLE, false), probe.probe(linked.resolve("vidéo.avi")));
    }

    @Test
    void reportsInconclusiveWhenARecognizedTrackHasNoPacketInTheSample() {
        assertEquals(Result.INCONCLUSIVE, FfprobeDiscovery.classify("""
                stream|codec_name=wmv2|codec_type=video|width=128|height=96|pix_fmt=yuv420p|nb_read_packets=N/A
                format|format_name=asf
                """));
    }

    @Test
    void identifiesInterlacingAndMultipleAudioTracksAsUnqualified() {
        assertEquals(Result.UNQUALIFIED, FfprobeDiscovery.classify("""
                stream|codec_name=h264|codec_type=video|width=128|height=96|field_order=tt|nb_read_packets=1
                format|format_name=mov,mp4,m4a,3gp,3g2,mj2
                """));
        assertEquals(Result.UNQUALIFIED, FfprobeDiscovery.classify("""
                stream|codec_name=h264|codec_type=video|width=128|height=96|field_order=progressive|nb_read_packets=1
                stream|codec_name=aac|codec_type=audio
                stream|codec_name=aac|codec_type=audio
                format|format_name=mov,mp4,m4a,3gp,3g2,mj2
                """));
    }

    @Test
    @EnabledIfSystemProperty(named = "media.integration", matches = "true")
    void recognizesRenamedAndExtensionlessVideosAndUnsupportedLegacyProfiles() throws Exception {
        Path mp4 = video("vidéo sans extension", "mpeg4", "mp4");
        Path avi = video("AVI renommé.txt", "mpeg4", "avi");
        Path wmv = video("WMV renommé.mp4", "wmv2", "asf");
        Path olderWmv = video("vidéo wmv1.wmv", "wmv1", "asf");

        for (Path source : List.of(mp4, avi, wmv)) {
            byte[] original = Files.readAllBytes(source);
            assertEquals(new Observation(Result.VIDEO, true), probe.probe(source), source::toString);
            assertArrayEquals(original, Files.readAllBytes(source));
        }
        assertEquals(new Observation(Result.UNQUALIFIED, true), probe.probe(olderWmv));

        Path truncated = Files.write(directory.resolve("en-tête seulement.avi"),
                Arrays.copyOf(Files.readAllBytes(avi), 24));
        assertEquals(new Observation(Result.UNREADABLE, true), probe.probe(truncated));
    }

    @Test
    @EnabledIfSystemProperty(named = "media.integration", matches = "true")
    void identifiesUnsupportedPixelsInARenamedMp4() throws Exception {
        Path source = directory.resolve("vidéo 4-4-4.data");
        ffmpeg(source, List.of("-f", "lavfi", "-i", "testsrc2=size=128x96:rate=25", "-t", "2",
                "-c:v", "libx264", "-pix_fmt", "yuv444p", "-f", "mp4"));

        assertEquals(new Observation(Result.UNQUALIFIED, true), probe.probe(source));
    }

    @Test
    @EnabledIfSystemProperty(named = "media.integration", matches = "true")
    void identifiesUnsupportedHdrTransferInARenamedMp4() throws Exception {
        Path source = directory.resolve("vidéo PQ.data");
        ffmpeg(source, List.of("-f", "lavfi", "-i", "testsrc2=size=128x96:rate=25", "-t", "2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p10le",
                "-x264-params", "colorprim=bt2020:transfer=smpte2084:colormatrix=bt2020nc", "-f", "mp4"));

        assertEquals(new Observation(Result.UNQUALIFIED, true), probe.probe(source));
    }

    @Test
    @EnabledIfSystemProperty(named = "media.integration", matches = "true")
    void identifiesSubtitlesAndChaptersInRenamedMatroskaVideos() throws Exception {
        Path video = video("video.mp4", "mpeg4", "mp4");
        Path subtitles = Files.writeString(directory.resolve("subtitles.srt"),
                "1\n00:00:00,000 --> 00:00:01,000\nSubtitle\n");
        Path chapters = Files.writeString(directory.resolve("chapters.ffmeta"),
                ";FFMETADATA1\n[CHAPTER]\nTIMEBASE=1/1000\nSTART=0\nEND=2000\ntitle=Chapter\n");
        Path withSubtitles = directory.resolve("vidéo sous-titrée");
        Path withChapters = directory.resolve("vidéo avec chapitre");
        ffmpeg(withSubtitles, List.of("-i", video.toString(), "-i", subtitles.toString(),
                "-map", "0:v", "-map", "1:s", "-c", "copy", "-f", "matroska"));
        ffmpeg(withChapters, List.of("-i", video.toString(), "-f", "ffmetadata", "-i", chapters.toString(),
                "-map_chapters", "1", "-c", "copy", "-f", "matroska"));

        assertEquals(new Observation(Result.UNQUALIFIED, true), probe.probe(withSubtitles));
        assertEquals(new Observation(Result.UNQUALIFIED, true), probe.probe(withChapters));
    }

    @Test
    void retainsQualifiedCameraDataTracksInTheSearch() {
        assertEquals(Result.VIDEO, FfprobeDiscovery.classify("""
                stream|codec_name=h264|codec_type=video|width=128|height=96|pix_fmt=yuv422p10le|nb_read_packets=1
                stream|codec_type=data|codec_tag_string=tmcd
                stream|codec_type=data|codec_tag_string=rtmd
                format|format_name=mov,mp4,m4a,3gp,3g2,mj2
                """));
    }

    @Test
    @EnabledIfSystemProperty(named = "media.integration", matches = "true")
    void doesNotTreatAnAudioCoverAsATimedVideoTrack() throws Exception {
        Path audio = directory.resolve("audio avec pochette.mp4");
        ffmpeg(audio, List.of("-f", "lavfi", "-i", "sine=frequency=370:sample_rate=44100",
                "-f", "lavfi", "-i", "color=blue:size=64x64:rate=1", "-t", "2",
                "-c:a", "aac", "-c:v", "mjpeg", "-frames:v", "1", "-disposition:v", "attached_pic"));

        assertEquals(new Observation(Result.NOT_VIDEO, true), probe.probe(audio));
    }

    @Test
    @EnabledIfSystemProperty(named = "media.integration", matches = "true")
    void keepsLargeMovWithTailMetadataInconclusiveWithinThePrefixBudget() throws Exception {
        Path small = video("tail.mp4", "mpeg4", "mp4");
        byte[] source = Files.readAllBytes(small);
        int moov = atomPosition(source, "moov");
        int padding = 6 * 1024 * 1024;
        Path large = directory.resolve("tail au-delà de la limite");
        // The extra top-level box comes after the media, so the existing absolute media offsets stay valid.
        try (var output = Files.newByteChannel(large, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            output.write(ByteBuffer.wrap(source, 0, moov));
            output.write(ByteBuffer.allocate(8).putInt(padding).put("free".getBytes(StandardCharsets.US_ASCII)).flip());
            output.position((long) moov + padding);
            output.write(ByteBuffer.wrap(source, moov, source.length - moov));
        }

        assertEquals("mpeg4", new Ffprobe().inspect(large).codec());
        assertEquals(new Observation(Result.INCONCLUSIVE, true), probe.probe(large));
    }

    private Path video(String name, String codec, String format) throws Exception {
        Path output = directory.resolve(name);
        ffmpeg(output, List.of("-f", "lavfi", "-i", "testsrc2=size=128x96:rate=25", "-t", "2",
                "-c:v", codec, "-f", format));
        return output;
    }

    private static void ffmpeg(Path output, List<String> options) throws Exception {
        // The qualified fixture generator includes legacy encoders that the private app bundle only decodes.
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-n"));
        command.addAll(options);
        command.add(output.toString());
        Process process = new ProcessBuilder(command).inheritIO().start();
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "The test media generation timed out");
            assertEquals(0, process.exitValue(), "FFmpeg did not generate the test media");
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private static int atomPosition(byte[] source, String name) {
        for (int position = 0; position < source.length - 8; ) {
            var box = ByteBuffer.wrap(source, position, 8);
            int size = box.getInt();
            if (box.getInt() == ByteBuffer.wrap(name.getBytes(StandardCharsets.US_ASCII)).getInt()) {
                return position;
            }
            if (size < 8) {
                break;
            }
            position += size;
        }
        throw new AssertionError("Expected a top-level " + name + " atom in the test fixture");
    }
}
