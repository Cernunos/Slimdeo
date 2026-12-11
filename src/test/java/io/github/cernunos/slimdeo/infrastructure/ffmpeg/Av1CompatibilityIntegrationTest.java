// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import io.github.cernunos.slimdeo.application.AnalyzeAv1Batch;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.Av1ConversionResult;
import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException.Reason;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.CheckResult;
import io.github.cernunos.slimdeo.domain.PublicationEvidence.MediaCheck;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class Av1CompatibilityIntegrationTest {
    private static final String PICTURE = "testsrc2=size=320x180:rate=25";
    private static final String STEREO = "aevalsrc=0.23*sin(2*PI*440*t)|0.18*sin(2*PI*673*t):s=48000:c=stereo";
    private static final String SURROUND = "aevalsrc=0.15*sin(2*PI*233*t)|0.14*sin(2*PI*271*t)|0.13*sin(2*PI*317*t)"
            + "|0.12*sin(2*PI*53*t)|0.11*sin(2*PI*389*t)|0.10*sin(2*PI*431*t)|0.09*sin(2*PI*467*t)"
            + "|0.08*sin(2*PI*503*t):s=48000:c=7.1";
    private static final String BT_709 = "colorprim=bt709:transfer=bt709:colormatrix=bt709:range=tv:chromaloc=0";
    private static final Duration TIMEOUT = Duration.ofMinutes(1);
    private static final int TARGET = 97;
    private static final int AAC_SAMPLES = 197_760;

    @TempDir
    Path directory;

    @Test
    void convertsBt709Mp4AndKeepsTheAacProgramWithoutPrimingOrTailPadding() throws Exception {
        var source = camera("caméra AAC.mp4", "0", List.of("-c:a", "aac", "-b:a", "160k"));
        var original = Files.readAllBytes(source);
        var output = directory.resolve("sortie FLAC.mkv");
        var sourceTimeline = audioTimeline(source);
        assertEquals(0, sourceTimeline.first().compareTo(BigDecimal.ZERO));
        String packetReport = ffprobe(source, "a:0", "packet=pts:packet_side_data=side_data_type,skip_samples");
        try (var packets = new ProbeRows(packetReport, "packet")) {
            var priming = packets.next();
            assertEquals(-1024, priming.number("pts"));
            assertEquals("1024", priming.sideData().getFirst().get("skip_samples"));
        }
        // The fixture ends inside an AAC access unit. FFmpeg decodes the final padding samples.
        assertTrue(sourceTimeline.samples() > AAC_SAMPLES);

        var result = converter().convert(source, output, TARGET, AudioMode.AUTO, step -> { });

        assertVerified(result, source, original, 103);
        assertStream(output, "a:0", "codec_name,sample_rate,channels,channel_layout,bits_per_raw_sample",
                "flac", "48000", "2", "stereo", "24");
        assertColor(source, output);
        var outputTimeline = audioTimeline(output);
        assertEquals(AAC_SAMPLES, outputTimeline.samples());
        assertWithinMillisecond(sourceTimeline.first(), outputTimeline.first());
        assertWithinMillisecond(new BigDecimal("4.12"), outputTimeline.end());
        assertEquals(audioHash(source, List.of("-af", "atrim=end_sample=" + AAC_SAMPLES)),
                audioHash(output, List.of()));
        assertOnlyMedia(source, output);
    }

    @Test
    void acceptsAnImplicitH264LimitedRangeAndRejectsAnExplicitRangeChange() throws Exception {
        var source = directory.resolve("sans signalement.mp4");
        ffmpeg("-f", "lavfi", "-i", PICTURE, "-t", "2", "-c:v", "libx264", "-qp", "0", "-pix_fmt", "yuv420p",
                source.toString());
        var original = Files.readAllBytes(source);
        var output = directory.resolve("plage identique.mkv");
        var result = converter().convert(source, output, TARGET, AudioMode.COPY, step -> { });
        assertVerified(result, source, original, 50);
        assertStream(output, "v:0", "color_range", "tv");

        var changed = directory.resolve("plage modifiée.mkv");
        ffmpeg("-i", source.toString(), "-vf", "setparams=range=full", "-color_range", "pc", "-c:v", "libsvtav1",
                "-preset", "8", "-crf", "26", "-svtav1-params", "lp=4", changed.toString());
        assertStream(changed, "v:0", "color_range", "pc");
        var work = Files.createDirectory(directory.resolve("controle"));
        var evidence = new FfmpegAv1Verifier().verify(source, changed, work, AudioMode.COPY);
        assertEquals(CheckResult.FAILED, evidence.mediaChecks().get(MediaCheck.COLOR));
        assertArrayEquals(original, Files.readAllBytes(source));
    }

    @Test
    void convertsFullRange8BitH264AndKeepsTheOriginalSampleRangeAndChromaPosition() throws Exception {
        var source = directory.resolve("caméra pleine plage.mov");
        // Exercise all 256 sample codes in the luma and chroma planes, including values outside TV range.
        String fullRange = "nullsrc=s=320x180:r=25,geq=lum='mod(X+Y*2+N*7,256)'"
                + ":cb='mod(X*3+Y+N*7,256)':cr='mod(X+Y*3+N*7,256)',setparams=range=full";
        ffmpeg("-f", "lavfi", "-i", fullRange, "-f", "lavfi", "-i", STEREO, "-t", "2",
                "-c:v", "libx264", "-qp", "0", "-threads:v", "2", "-pix_fmt", "yuv420p",
                "-x264-params", "colorprim=bt709:transfer=bt709:colormatrix=bt709:range=pc:chromaloc=0",
                "-color_range", "pc", "-c:a", "pcm_s16le", source.toString());
        var original = Files.readAllBytes(source);
        String fields = "pix_fmt,color_range,color_space,color_transfer,color_primaries,chroma_location";
        assertStream(source, "v:0", fields, "yuvj420p", "pc", "bt709", "bt709", "bt709", "left");

        var sampleWork = Files.createDirectory(directory.resolve("extraits"));
        var encoder = new FfmpegAv1Encoder();
        try (var samples = encoder.prepareSamples(source, Duration.ofSeconds(2), sampleWork)) {
            Path reference;
            try (var paths = Files.walk(sampleWork)) {
                reference = paths.filter(path -> path.getFileName().toString().equals("reference-0.mkv"))
                        .findFirst().orElseThrow();
            }
            assertStream(reference, "v:0", fields, "yuv420p", "pc", "bt709", "bt709", "bt709", "left");
            assertEquals(videoHash(source, "yuvj420p"), videoHash(reference, "yuv420p"));
            assertEquals(Coverage.EXCERPTS, samples.measure(26).measurement().orElseThrow().coverage());
        }

        var output = directory.resolve("pleine plage vérifiée.mkv");
        var result = converter().convert(source, output, TARGET, AudioMode.FLAC, step -> { });
        assertVerified(result, source, original, 50);
        assertStream(output, "v:0", fields, "yuv420p", "pc", "bt709", "bt709", "bt709", "left");
        assertEquals(audioHash(source, List.of()), audioHash(output, List.of()));

        var changed = directory.resolve("plage changée.mkv");
        ffmpeg("-i", output.toString(), "-vf", "setparams=range=limited", "-color_range", "tv", "-c:v", "libsvtav1",
                "-preset", "8", "-crf", "26", "-svtav1-params", "lp=4", "-c:a", "copy", changed.toString());
        var work = Files.createDirectory(directory.resolve("controle"));
        var evidence = new FfmpegAv1Verifier().verify(source, changed, work, AudioMode.FLAC);
        assertEquals(CheckResult.FAILED, evidence.mediaChecks().get(MediaCheck.COLOR));
        assertTrue(evidence.measurement().isEmpty());
        assertArrayEquals(original, Files.readAllBytes(source));
    }

    @Test
    void convertsCameraLikeMovAndPreservesItsDelayedStereoPcm24Samples() throws Exception {
        var source = camera("caméra PCM.mov", "0.125", List.of("-c:a", "pcm_s24le"));
        var original = Files.readAllBytes(source);
        var output = directory.resolve("sortie PCM.mkv");
        var sourceTimeline = audioTimeline(source);
        assertEquals(0, sourceTimeline.first().compareTo(new BigDecimal("0.125")));

        var result = converter().convert(source, output, TARGET, AudioMode.PCM, step -> { });

        assertVerified(result, source, original, 103);
        assertStream(output, "a:0", "codec_name,sample_rate,channels,bits_per_sample",
                "pcm_s24le", "48000", "2", "24");
        assertColor(source, output);
        var outputTimeline = audioTimeline(output);
        assertEquals(sourceTimeline.samples(), outputTimeline.samples());
        assertWithinMillisecond(sourceTimeline.first(), outputTimeline.first());
        assertWithinMillisecond(sourceTimeline.end(), outputTimeline.end());
        assertEquals(audioHash(source, List.of()), audioHash(output, List.of()));
        assertOnlyMedia(source, output);
    }

    @Test
    void convertsMatroskaWithSignalledSurroundAndPreservesChannelOrderAt24Bits() throws Exception {
        var source = directory.resolve("ensemble 7.1.mkv");
        ffmpeg("-f", "lavfi", "-i", PICTURE, "-f", "lavfi", "-i", SURROUND, "-t", "3.2",
                "-map", "0:v:0", "-map", "1:a:0", "-c:v", "ffv1", "-pix_fmt", "yuv420p",
                "-c:a", "flac", "-sample_fmt", "s32", "-bits_per_raw_sample", "24",
                "-compression_level", "0", source.toString());
        var original = Files.readAllBytes(source);
        var output = directory.resolve("sortie 7.1.mkv");

        var result = converter().convert(source, output, TARGET, AudioMode.FLAC, step -> { });

        assertVerified(result, source, original, 80);
        assertStream(output, "a:0", "codec_name,sample_rate,channels,channel_layout,bits_per_raw_sample",
                "flac", "48000", "8", "7.1", "24");
        assertEquals(153_600, audioTimeline(output).samples());
        // Every input channel carries a different waveform, so equality also verifies ordering.
        assertEquals(audioHash(source, List.of()), audioHash(output, List.of()));
        assertOnlyMedia(source, output);
    }

    @Test
    void rejectsAudioWhoseContentOrRelativeStartTimeChanged() throws Exception {
        var source = camera("audio aligné.mov", "0.125", List.of("-c:a", "pcm_s24le"));
        var original = Files.readAllBytes(source);
        var output = directory.resolve("admissible.mkv");
        assertTrue(converter().convert(source, output, TARGET, AudioMode.FLAC, step -> { }).published());
        var quieter = directory.resolve("audio modifié.mkv");
        ffmpeg("-i", output.toString(), "-map", "0:v:0", "-map", "0:a:0", "-c:v", "copy",
                "-af", "volume=0.5", "-c:a", "flac", "-sample_fmt", "s32", "-bits_per_raw_sample", "24",
                quieter.toString());
        var shifted = directory.resolve("audio décalé.mkv");
        ffmpeg("-copyts", "-i", output.toString(), "-itsoffset", "0.080", "-i", output.toString(),
                "-map", "0:v:0", "-map", "1:a:0", "-c", "copy", shifted.toString());
        assertNotEquals(audioHash(output, List.of()), audioHash(quieter, List.of()));
        assertEquals(audioHash(output, List.of()), audioHash(shifted, List.of()));
        assertWithinMillisecond(audioTimeline(output).first().add(new BigDecimal("0.080")),
                audioTimeline(shifted).first());
        var verifier = new FfmpegAv1Verifier();
        var scratch = Files.createDirectory(directory.resolve("controle"));

        for (var candidate : List.of(quieter, shifted)) {
            var evidence = verifier.verify(source, candidate, scratch, AudioMode.FLAC);
            assertTrue(evidence.mediaChecks().containsValue(CheckResult.FAILED), evidence::toString);
            assertTrue(evidence.measurement().isEmpty());
        }
        assertArrayEquals(original, Files.readAllBytes(source));
    }

    @Test
    void convertsUhdH264At50FramesPerSecondWithPcm() throws Exception {
        var source = directory.resolve("UHD 50p PCM.mp4");
        ffmpeg("-f", "lavfi", "-i", "color=c=black:s=3840x2160:r=50", "-f", "lavfi", "-i", STEREO,
                "-t", "0.12", "-c:v", "libx264", "-preset", "ultrafast", "-threads:v", "2", "-pix_fmt", "yuv420p",
                "-x264-params", BT_709, "-c:a", "pcm_s16le", source.toString());
        var sourceBytes = Files.readAllBytes(source);
        var verifiedOutput = directory.resolve("UHD vérifiée.mkv");
        var result = converter().convert(source, verifiedOutput, TARGET, AudioMode.AUTO, step -> { });
        assertVerified(result, source, sourceBytes, 6);
    }

    @Test
    void convertsTenBit422CameraLikeMovIntoAv1ProfessionalAndPreservesAudio() throws Exception {
        var source = directory.resolve("caméra 422.mov");
        ffmpeg("-f", "lavfi", "-i", "testsrc2=size=352x288:rate=50,format=yuv422p10le", "-f", "lavfi", "-i", STEREO,
                "-t", "1.24", "-c:v", "libx264", "-preset", "ultrafast", "-profile:v", "high422", "-crf", "8",
                "-pix_fmt", "yuv422p10le", "-x264-params", BT_709, "-c:a", "pcm_s16le", source.toString());
        var original = Files.readAllBytes(source);
        var output = directory.resolve("AV1 Professional.mkv");
        var result = converter().convert(source, output, TARGET, AudioMode.FLAC, step -> { });

        assertVerified(result, source, original, 62);
        assertStream(output, "v:0", "codec_name,profile,pix_fmt,r_frame_rate", "av1", "Professional", "yuv422p10le", "50/1");
        assertColor(source, output);
        assertStream(output, "a:0", "codec_name,channels,sample_rate", "flac", "2", "48000");
        assertEquals(audioHash(source, List.of()), audioHash(output, List.of()));
        byte[] published = Files.readAllBytes(output);
        assertThrows(FileAlreadyExistsException.class,
                () -> converter().convert(source, output, TARGET, AudioMode.FLAC, step -> { }));
        assertArrayEquals(published, Files.readAllBytes(output));
        assertOnlyMedia(source, output);
    }

    @Test
    void reportsTheDetected444PixelFormatInAnalysisAndConversionAndLeavesTheOriginalIntact() throws Exception {
        var source = directory.resolve("source hors profil.mp4");
        ffmpeg("-f", "lavfi", "-i", PICTURE + ",format=yuv444p10le", "-t", "1",
                "-c:v", "libx264", "-profile:v", "high444", "-g", "1", "-pix_fmt", "yuv444p10le",
                "-color_range", "tv", source.toString());
        var original = Files.readAllBytes(source);
        var files = new LocalBatchFiles();
        var plan = new PlanAv1Batch(files).plan(new BatchRequest(List.of(source), List.of(), Optional.empty(),
                false, "-av1"));
        var output = plan.entries().getFirst().destination().orElseThrow();
        var converter = converter();

        var estimate = new AnalyzeAv1Batch(converter, files).analyze(plan, TARGET, AudioMode.AUTO, index -> { }).getFirst();
        var analysisError = assertInstanceOf(UnsupportedSourceException.class, estimate.error().orElseThrow());

        var rejection = assertThrows(UnsupportedSourceException.class,
                () -> converter.convert(source, output, TARGET, AudioMode.AUTO, step -> { }));

        assertEquals(Reason.UNSUPPORTED_PIXEL_FORMAT, analysisError.reason());
        assertEquals(Optional.of("yuv444p10le"), analysisError.detectedPixelFormat());
        assertEquals(Reason.UNSUPPORTED_PIXEL_FORMAT, rejection.reason());
        assertEquals(analysisError.detectedPixelFormat(), rejection.detectedPixelFormat());
        assertFalse(Files.exists(output));
        assertArrayEquals(original, Files.readAllBytes(source));
        assertOnlyMedia(source);
    }

    @Test
    void identifiesTheDeclaredTransferEvenWithSupported8Bit420Pixels() throws Exception {
        var source = directory.resolve("transfert non qualifié.mp4");
        ffmpeg("-f", "lavfi", "-i", PICTURE, "-t", "1", "-c:v", "libx264", "-preset", "ultrafast",
                "-pix_fmt", "yuv420p", "-x264-params", "colorprim=bt2020:transfer=smpte2084:colormatrix=bt2020nc:range=tv",
                source.toString());
        var scratch = Files.createDirectory(directory.resolve("controle"));

        var rejection = assertThrows(UnsupportedSourceException.class,
                () -> new FfmpegAv1Verifier().validateSource(source, scratch, AudioMode.AUTO));

        assertEquals(Reason.UNSUPPORTED_COLOR_TRANSFER, rejection.reason());
    }

    private Path camera(String name, String audioOffset, List<String> audioOptions) throws Exception {
        var file = directory.resolve(name);
        var args = new ArrayList<>(List.of("-f", "lavfi", "-i", PICTURE, "-itsoffset", audioOffset,
                "-f", "lavfi", "-i", STEREO, "-t", "4.12", "-map", "0:v:0", "-map", "1:a:0",
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "5", "-pix_fmt", "yuv420p",
                "-x264-params", BT_709));
        args.addAll(audioOptions);
        args.add(file.toString());
        ffmpeg(args.toArray(String[]::new));
        return file;
    }

    private ConvertAv1 converter() {
        return new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(), new LocalConversionWorkspace(),
                new FfmpegToolsProbe());
    }

    private void assertVerified(Av1ConversionResult result, Path source, byte[] original, long frames) throws Exception {
        assertTrue(result.published(), result::toString);
        assertEquals(TARGET, result.targetVmaf());
        var score = result.vmafScore().orElseThrow();
        assertTrue(score.compareTo(BigDecimal.valueOf(TARGET)) >= 0);
        assertTrue(Files.size(result.destination()) < original.length);
        assertArrayEquals(original, Files.readAllBytes(source));
        var measured = VmafScorer.measure(source, result.destination(), directory, Coverage.FULL_FILE, TIMEOUT);
        assertEquals(frames, measured.frameCount());
        assertEquals(0, measured.measurement().score().compareTo(score));
        var passage = result.passage().orElseThrow();
        assertTrue(passage.firstFrame() >= 0);
        assertTrue(passage.firstFrame() + passage.frameCount() <= frames);
    }

    private void assertColor(Path source, Path output) throws IOException, InterruptedException {
        String fields = "color_range,color_space,color_transfer,color_primaries,chroma_location";
        assertStream(source, "v:0", fields, "tv", "bt709", "bt709", "bt709", "left");
        assertStream(output, "v:0", fields, "tv", "bt709", "bt709", "bt709", "left");
    }

    private void assertStream(Path file, String selection, String fields, String... values)
            throws IOException, InterruptedException {
        String report = ffprobe(file, selection, "stream=" + fields);
        try (var rows = new ProbeRows(report, "stream")) {
            var row = rows.next();
            var actual = Arrays.stream(fields.split(",")).map(row::field).toList();
            assertEquals(List.of(values), actual);
        }
    }

    private AudioTimeline audioTimeline(Path file) throws IOException, InterruptedException {
        String report = ffprobe(file, "a:0", "frame=pts_time,nb_samples");
        BigDecimal first;
        BigDecimal end = BigDecimal.ZERO;
        long count = 0;
        try (var rows = new ProbeRows(report, "frame")) {
            var frame = rows.next();
            first = new BigDecimal(frame.field("pts_time"));
            for (; frame != null; frame = rows.next()) {
                long samples = frame.number("nb_samples");
                count += samples;
                var span = BigDecimal.valueOf(samples).divide(BigDecimal.valueOf(48_000), MathContext.DECIMAL128);
                end = new BigDecimal(frame.field("pts_time")).add(span);
            }
        }
        return new AudioTimeline(first, end, count);
    }

    private String ffprobe(Path file, String selection, String entries) throws IOException, InterruptedException {
        return MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-select_streams", selection,
                "-show_entries", entries, "-of", "xml", file.toString()), TIMEOUT);
    }

    private String audioHash(Path file, List<String> filters) throws IOException, InterruptedException {
        var args = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-xerror", "-i", file.toString(),
                "-map", "0:a:0"));
        args.addAll(filters);
        args.addAll(List.of("-c:a", "pcm_s24le", "-f", "hash", "-hash", "SHA256", "-"));
        String result = MediaCommands.run(directory, args, TIMEOUT).strip();
        assertTrue(result.matches("SHA256=[0-9a-f]{64}"), result);
        return result;
    }

    private String videoHash(Path file, String pixelFormat) throws IOException, InterruptedException {
        return MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-xerror", "-i", file.toString(),
                "-map", "0:v:0", "-pix_fmt", "+" + pixelFormat, "-c:v", "rawvideo", "-f", "hash", "-hash", "SHA256", "-"),
                TIMEOUT).strip();
    }

    private void ffmpeg(String... arguments) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-xerror", "-n"));
        command.addAll(List.of(arguments));
        MediaCommands.run(directory, command, TIMEOUT);
    }

    private void assertOnlyMedia(Path... expected) throws IOException {
        try (var contents = Files.list(directory)) {
            assertEquals(Set.of(expected), contents.collect(Collectors.toSet()));
        }
    }

    private static void assertWithinMillisecond(BigDecimal expected, BigDecimal actual) {
        assertTrue(expected.subtract(actual).abs().compareTo(new BigDecimal("0.001")) <= 0,
                () -> "Expected time " + expected + " but was " + actual);
    }

    private record AudioTimeline(BigDecimal first, BigDecimal end, long samples) { }
}
