// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.Box;

import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.type;
import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.sha256;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class Mp4PortraitIntegrationTest {
    private static final Duration TOOL_TIMEOUT = Duration.ofSeconds(30);
    private static final BigDecimal MAX_DIFFERENCE = new BigDecimal("0.001");
    private static final String BT709 = "setparams=range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709";
    @TempDir
    Path directory;

    @ParameterizedTest
    @EnumSource(value = AudioMode.class, names = {"AUTO", "COPY"})
    void analyzesAndPublishesAnUneditedPortraitWithVariablePresentationTimes(AudioMode audioMode) throws Exception {
        assertAnalyzesAndPublishes(portrait(Presentation.MANY_GAPS, 90, 1), audioMode, 48, true);
    }

    @ParameterizedTest
    @CsvSource({"-90,true", "180,false"})
    void publishesTheSamePresentationAsFfmpegAutorotation(int rotation, boolean quarterTurn) throws Exception {
        Path source = portrait(Presentation.MANY_GAPS, rotation, 0);
        Path destination = assertAnalyzesAndPublishes(source, AudioMode.AUTO, 48, quarterTurn);

        // Using the decoder's original display matrix here gives a reference independent of Slimdeo's filter.
        BigDecimal vmaf = new QuickTimeDisplayTestMedia(directory).vmaf(source, destination, 48, "");
        assertTrue(vmaf.compareTo(BigDecimal.valueOf(95)) >= 0, vmaf::toString);
    }

    @ParameterizedTest
    @EnumSource(value = AudioMode.class, names = {"AUTO", "COPY"})
    void publishesAnAlmostConstantPortraitWithAShorterVideoHeaderAndLongerAudio(AudioMode audioMode) throws Exception {
        Path source = portrait(Presentation.SINGLE_GAP, 90, -2);

        Path destination = assertAnalyzesAndPublishes(source, audioMode, 62, true);

        var videoEnd = frames(destination).getLast().end();
        assertWithinTolerance(new BigDecimal("2.071400"), videoEnd);
        var expectedAudioEnd = new BigDecimal("2.112000");
        assertWithinTolerance(expectedAudioEnd, audioEnd(source));
        var convertedAudioEnd = audioEnd(destination);
        assertWithinTolerance(expectedAudioEnd, convertedAudioEnd);
        assertTrue(convertedAudioEnd.compareTo(videoEnd) > 0);
    }

    @ParameterizedTest
    @EnumSource(value = AudioMode.class, names = {"AUTO", "COPY"})
    void publishesAnAudioFirstPortraitWithOffset24KilohertzStereo(AudioMode audioMode) throws Exception {
        Path source = portraitWithOffsetAac("30", "2", Presentation.MANY_GAPS.schedule, 24_000, "1.621333333", 108);
        byte[] sourceDigest = sha256(source);
        var original = FfmpegTrackLayout.read(source, directory, false);
        var audio = original.audio().orElseThrow();
        assertEquals("24000", audio.field("sample_rate"));
        assertEquals("0", audio.field("index"));
        assertEquals("108", audio.field("start_pts"));
        assertEquals("High", original.video().field("profile"));

        Path destination = directory.resolve("portrait-24k-av1.mkv");
        var converter = BoundedH264AnalysisIntegrationTest.converter();
        var analysis = converter.analyze(source, Files.size(source), 97, audioMode, converter.validateTools());
        assertTrue(analysis.reachesSampleTarget(), analysis::toString);
        var result = converter.convert(source, destination, 97, audioMode, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertEquals(48, result.publicationReceipt().orElseThrow().measuredFrames());
        assertTrue(result.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(97)) >= 0);
        assertTrue(Files.size(destination) < Files.size(source));
        var converted = FfmpegTrackLayout.read(destination, directory, true);
        assertEquals("24000", converted.audio().orElseThrow().field("sample_rate"));
        assertEquals(Optional.of(audioMode == AudioMode.COPY ? "aac" : "flac"), result.outputAudioCodec());
        assertWithinTolerance(audioLead(original), audioLead(converted));
        assertEquals(audioPcm(source, audioMode), audioPcm(destination, audioMode));
        assertPresentation(source, destination, true);
        assertTimeline(source, destination, 48);
        assertArrayEquals(sourceDigest, sha256(source));
    }

    @Test
    void preservesTheAudioFirstPortraitClockWithOneTickIntervalsAndAccumulatedDrift() throws Exception {
        Path source = portraitWithOffsetAac("30000/1001", "10.14", "settb=1/90000,setpts=N*3002+floor(61*N/304)",
                24_000, "10.112", 108);
        var original = FfmpegTrackLayout.read(source, directory, false);
        assertEquals("30000/1001", original.video().field("r_frame_rate"));
        assertEquals("912669", original.video().field("duration_ts"));
        assertEquals("108", original.audio().orElseThrow().field("start_pts"));
        assertAnalyzesAndPublishes(source, AudioMode.AUTO, 304, true);
    }

    @Test
    void verifiesMatroskaInteriorDurationsAgainstTheNextPortraitTimestamp() throws Exception {
        Path source = portraitWithOffsetAac("60", "9.58", "settb=1/90000,setpts=N*1500+floor(5178*N/574)",
                48_000, "9.6", 446);
        var original = FfmpegTrackLayout.read(source, directory, false);
        assertEquals("867678", original.video().field("duration_ts"));
        assertEquals("446", original.audio().orElseThrow().field("start_pts"));
        assertAnalyzesAndPublishes(source, AudioMode.AUTO, 575, true, false);
    }

    private static BigDecimal audioLead(FfmpegTrackLayout.Tracks tracks) throws IOException {
        return start(tracks.audio().orElseThrow()).subtract(start(tracks.video()));
    }

    private static BigDecimal start(ProbeRows.Row track) throws IOException {
        return FfmpegTimestamps.time(track.number("start_pts"), FfmpegTimestamps.timeBase(track));
    }

    private Path assertAnalyzesAndPublishes(Path source, AudioMode audioMode, int expectedFrames, boolean quarterTurn) throws Exception {
        return assertAnalyzesAndPublishes(source, audioMode, expectedFrames, quarterTurn, true);
    }

    private Path assertAnalyzesAndPublishes(Path source, AudioMode audioMode, int expectedFrames, boolean quarterTurn,
                                           boolean explicitInteriorDurations) throws Exception {
        byte[] sourceDigest = sha256(source);
        Path destination = directory.resolve("portrait-av1.mkv");
        var converter = BoundedH264AnalysisIntegrationTest.converter();
        var analysis = converter.analyze(source, Files.size(source), 95, audioMode, converter.validateTools());
        assertTrue(analysis.reachesSampleTarget(), analysis::toString);

        var result = converter.convert(source, destination, 95, audioMode, ignored -> { });
        assertTrue(result.published(), result::toString);
        assertTrue(Files.size(destination) < Files.size(source));
        assertTrue(result.vmafScore().orElseThrow().compareTo(BigDecimal.valueOf(95)) >= 0, result::toString);
        assertEquals(expectedFrames, result.publicationReceipt().orElseThrow().measuredFrames());
        assertEquals(Optional.of(audioMode == AudioMode.COPY ? "aac" : "flac"), result.outputAudioCodec());
        assertPresentation(source, destination, quarterTurn);
        assertTimeline(source, destination, expectedFrames, explicitInteriorDurations);
        assertEquals(audioPcm(source, audioMode), audioPcm(destination, audioMode));

        byte[] destinationDigest = sha256(destination);
        assertThrows(FileAlreadyExistsException.class,
                () -> converter.convert(source, destination, 95, audioMode, ignored -> { }));
        assertArrayEquals(sourceDigest, sha256(source));
        assertArrayEquals(destinationDigest, sha256(destination));
        return destination;
    }

    @Test
    void refusesAVideoDurationInconsistentWithTheUneditedSampleTimes() throws Exception {
        assertRefusesDuration(portrait(Presentation.MANY_GAPS, 90, 2));
    }

    @Test
    void refusesAShorterVideoHeaderOutsideTheQualifiedOffset() throws Exception {
        assertRefusesDuration(portrait(Presentation.SINGLE_GAP, 90, -3));
    }

    @Test
    void publishesImplicitlySquareLimitedRangePortraitWithoutAddingColorTags() throws Exception {
        Path source = portrait(Presentation.MANY_GAPS, 90, 0, "setsar=0");
        var original = FfmpegTrackLayout.read(source, directory, false).video();
        assertEquals("", original.field("sample_aspect_ratio"));
        assertEquals("", original.field("color_range"));
        assertUntaggedColor(original);

        Path destination = assertAnalyzesAndPublishes(source, AudioMode.COPY, 48, true);

        var converted = FfmpegTrackLayout.read(destination, directory, true).video();
        assertEquals("1:1", converted.field("sample_aspect_ratio"));
        assertEquals("tv", converted.field("color_range"));
        assertUntaggedColor(converted);
    }

    @Test
    void refusesAPartiallyDeclaredColorDescription() throws Exception {
        Path source = portrait(Presentation.MANY_GAPS, 90, 0, "setparams=range=limited:colorspace=bt709");
        var original = FfmpegTrackLayout.read(source, directory, false).video();
        assertEquals("bt709", original.field("color_space"));
        assertEquals("", original.field("color_transfer"));

        var converter = BoundedH264AnalysisIntegrationTest.converter();
        var failure = assertThrows(UnsupportedSourceException.class,
                () -> converter.analyze(source, Files.size(source), 95, AudioMode.COPY, converter.validateTools()));
        assertEquals(Reason.MP4_DISPLAY_PROFILE, failure.reason());
    }

    private static void assertUntaggedColor(ProbeRows.Row video) {
        assertEquals("", video.field("color_space"));
        assertEquals("", video.field("color_transfer"));
        assertEquals("", video.field("color_primaries"));
    }

    private static void assertRefusesDuration(Path source) throws Exception {
        var converter = BoundedH264AnalysisIntegrationTest.converter();
        var failure = assertThrows(UnsupportedSourceException.class,
                () -> converter.analyze(source, Files.size(source), 95, AudioMode.COPY, converter.validateTools()));
        assertEquals(Reason.QUICKTIME_VIDEO_TIMELINE_DURATION, failure.reason());
    }

    @Test
    void refusesAnUnqualifiedOrientationMatrix() throws Exception {
        Path source = portrait(Presentation.MANY_GAPS, 45, 0);
        var converter = BoundedH264AnalysisIntegrationTest.converter();
        var failure = assertThrows(UnsupportedSourceException.class,
                () -> converter.analyze(source, Files.size(source), 95, AudioMode.COPY, converter.validateTools()));
        assertEquals(Reason.MP4_DISPLAY_MATRIX, failure.reason());
    }

    private Path portrait(Presentation presentation, int rotation, int extraHeaderTicks) throws Exception {
        return portrait(presentation, rotation, extraHeaderTicks, BT709);
    }

    private Path portraitWithOffsetAac(String videoRate, String videoDuration, String schedule, int audioRate,
                                       String audioDuration, int audioLeadSamples) throws Exception {
        Path raster = directory.resolve("raster-with-offset.mp4");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=" + videoRate + ":duration=" + videoDuration,
                "-f", "lavfi", "-i", "aevalsrc=0.25*sin(2*PI*440*t)|0.1*sin(2*PI*700*t):s=" + audioRate + ":d=" + audioDuration,
                "-map", "1:a:0", "-map", "0:v:0", "-vf", schedule + "," + BT709,
                "-c:v", "libx264", "-preset", "veryfast", "-qp", "1", "-profile:v", "high", "-threads:v", "2",
                "-bf", "0", "-pix_fmt", "yuv420p", "-fps_mode", "passthrough", "-enc_time_base:v", "filter", "-c:a", "aac", "-b:a", "96k",
                "-af", "asetpts=PTS+" + (1024 + audioLeadSamples), "-movie_timescale", Integer.toString(audioRate),
                "-video_track_timescale", "90000",
                raster.toString()), TOOL_TIMEOUT);
        Path source = directory.resolve("portrait-offset.mp4");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-display_rotation:v:0", "-90", "-i", raster.toString(), "-map", "0", "-c", "copy",
                "-movie_timescale", Integer.toString(audioRate), "-video_track_timescale", "90000", source.toString()), TOOL_TIMEOUT);
        try (var file = new RandomAccessFile(source.toFile(), "rw")) {
            var movie = box(file, 0, file.length(), "moov");
            var audio = box(file, movie.payload(), movie.end(), "trak");
            var video = box(file, audio.end(), movie.end(), "trak");
            var neutralEdit = box(file, video.payload(), video.end(), "edts");
            // Keep the audio offset in its own edit list while storing all video samples unedited.
            file.seek(neutralEdit.offset() + Integer.BYTES);
            file.writeInt(type("free"));
        }
        return source;
    }

    private Path portrait(Presentation presentation, int rotation, int extraHeaderTicks, String signaling) throws Exception {
        Path video = directory.resolve("raster.mp4");
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=30:duration=" + presentation.videoSeconds,
                "-f", "lavfi", "-i", "aevalsrc=0.25*sin(2*PI*440*t)|0.1*sin(2*PI*700*t):s=48000:d="
                        + presentation.audioSeconds,
                "-map", "0:v:0", "-map", "1:a:0", "-vf", presentation.schedule + "," + signaling,
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "0", "-threads:v", "2", "-bf", "0", "-pix_fmt", "yuv420p",
                "-fps_mode", "passthrough", "-c:a", "aac", "-b:a", "128k", "-use_editlist", "0"));
        if (presentation == Presentation.SINGLE_GAP) {
            // The AAC delay packet starts at zero and the 428-tick video gap survives encoding.
            command.addAll(List.of("-af", "asetpts=PTS+1024", "-enc_time_base:v", "filter"));
        }
        command.addAll(List.of("-video_track_timescale", "90000", video.toString()));
        MediaCommands.run(directory, command, TOOL_TIMEOUT);
        Path source = directory.resolve("portrait à cadence variable.mp4");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-display_rotation:v:0", Integer.toString(rotation), "-i", video.toString(), "-map", "0", "-c", "copy",
                "-use_editlist", "0", "-video_track_timescale", "90000", source.toString()), TOOL_TIMEOUT);
        try (var file = new RandomAccessFile(source.toFile(), "rw")) {
            var movie = box(file, 0, file.length(), "moov");
            var videoTrack = box(file, movie.payload(), movie.end(), "trak");
            var media = box(file, videoTrack.payload(), videoTrack.end(), "mdia");
            var header = box(file, media.payload(), media.end(), "mdhd");
            file.seek(header.payload());
            assertEquals(0, file.readInt());
            file.seek(header.payload() + 16);
            int duration = file.readInt();
            if (presentation == Presentation.SINGLE_GAP) {
                assertEquals(186_428, duration);
            }
            file.seek(header.payload() + 16);
            file.writeInt(duration + extraHeaderTicks);
        }
        return source;
    }

    private static Box box(RandomAccessFile file, long start, long end, String fourcc) throws IOException {
        for (long offset = start; offset < end; ) {
            var box = IsoMediaBoxes.header(file, offset, end);
            if (box.type() == type(fourcc)) {
                return box;
            }
            offset = box.end();
        }
        throw new IOException("Fixture box not found: " + fourcc);
    }

    private void assertPresentation(Path source, Path destination, boolean quarterTurn) throws Exception {
        var original = FfmpegTrackLayout.read(source, directory, false).video();
        var video = FfmpegTrackLayout.read(destination, directory, true).video();
        assertEquals(original.field(quarterTurn ? "height" : "width"), video.field("width"));
        assertEquals(original.field(quarterTurn ? "width" : "height"), video.field("height"));
        assertEquals(original.field("color_transfer"), video.field("color_transfer"));
        assertTrue(video.sideData().isEmpty(), video::toString);
    }

    private void assertTimeline(Path source, Path destination, int expectedFrames) throws Exception {
        assertTimeline(source, destination, expectedFrames, true);
    }

    private void assertTimeline(Path source, Path destination, int expectedFrames, boolean explicitInteriorDurations) throws Exception {
        var before = frames(source);
        var after = frames(destination);
        assertEquals(expectedFrames, before.size());
        assertEquals(before.size(), after.size());
        assertTrue(before.stream().map(FrameTime::duration).distinct().count() > 1);
        for (int index = 0; index < before.size(); index++) {
            var original = before.get(index);
            var converted = after.get(index);
            assertWithinTolerance(original.start(), converted.start());
            if (explicitInteriorDurations || index == before.size() - 1) {
                assertWithinTolerance(original.duration(), converted.duration());
                assertWithinTolerance(original.end(), converted.end());
            } else {
                assertWithinTolerance(before.get(index + 1).start().subtract(original.start()),
                        after.get(index + 1).start().subtract(converted.start()));
            }
        }
    }

    private List<FrameTime> frames(Path path) throws Exception {
        var probe = FfmpegTrackLayout.probe(path, "-select_streams", "v:0", "-show_entries",
                "frame=pts_time,duration_time");
        var result = new ArrayList<FrameTime>();
        try (var rows = new ProbeRows(MediaCommands.run(directory, probe, TOOL_TIMEOUT), "frame")) {
            for (var row = rows.next(); row != null; row = rows.next()) {
                result.add(new FrameTime(new BigDecimal(row.field("pts_time")), new BigDecimal(row.field("duration_time"))));
            }
        }
        return result;
    }

    private BigDecimal audioEnd(Path path) throws Exception {
        var probe = FfmpegTrackLayout.probe(path, "-select_streams", "a:0", "-show_entries", "frame=pts_time,nb_samples");
        try (var rows = new ProbeRows(MediaCommands.run(directory, probe, TOOL_TIMEOUT), "frame")) {
            ProbeRows.Row last = null;
            for (var row = rows.next(); row != null; row = rows.next()) {
                last = row;
            }
            if (last == null) {
                throw new IOException("No decoded audio in fixture: " + path);
            }
            var duration = new BigDecimal(last.field("nb_samples"))
                    .divide(BigDecimal.valueOf(48_000), 9, RoundingMode.HALF_UP);
            return new BigDecimal(last.field("pts_time")).add(duration);
        }
    }

    private static void assertWithinTolerance(BigDecimal source, BigDecimal candidate) {
        assertTrue(source.subtract(candidate).abs().compareTo(MAX_DIFFERENCE) <= 0, () -> source + " / " + candidate);
    }

    private MediaCommands.OutputDigest audioPcm(Path source, AudioMode audioMode) throws Exception {
        String format = audioMode == AudioMode.COPY ? "f32le" : "s24le";
        return MediaCommands.hashOutput(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-xerror",
                "-i", source.toString(), "-map", "0:a:0", "-dither_method", "none", "-c:a", "pcm_" + format,
                "-f", format, "pipe:1"), TOOL_TIMEOUT);
    }

    private record FrameTime(BigDecimal start, BigDecimal duration) {
        BigDecimal end() {
            return start.add(duration);
        }
    }

    private enum Presentation {
        MANY_GAPS("2", "1.6", "select=not(eq(mod(n\\,5)\\,1))"),
        SINGLE_GAP("2.0666666667", "2.090666666666667", "settb=1/90000,setpts=PTS+if(gt(N\\,0)\\,428\\,0)");

        final String videoSeconds;
        final String audioSeconds;
        final String schedule;

        Presentation(String videoSeconds, String audioSeconds, String schedule) {
            this.videoSeconds = videoSeconds;
            this.audioSeconds = audioSeconds;
            this.schedule = schedule;
        }
    }
}
