// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import io.github.cernunos.slimdeo.application.AnalyzeAv1Batch;
import io.github.cernunos.slimdeo.application.AudioMode;
import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.application.MkvSizeEstimate;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;
import io.github.cernunos.slimdeo.domain.PublicationDecision;
import io.github.cernunos.slimdeo.domain.PublicationPolicy;
import io.github.cernunos.slimdeo.domain.QualityTarget;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class FfmpegAacCopyIntegrationTest {
    private static final Duration MEDIA_TIMEOUT = Duration.ofSeconds(30);
    private static final BigDecimal TICK = new BigDecimal("0.001");
    private static final int PCM_STEREO_FRAME_BYTES = 2 * Float.BYTES;
    private static final String PICTURE =
            "setparams=range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709,setsar=1";

    @TempDir
    Path directory;

    @ParameterizedTest
    @CsvSource({"mkv, 32000", "mkv, 44100", "mkv, 48000", "mp4, 32000", "mp4, 44100", "mp4, 48000"})
    void publishesWhenTheFirstPacketDurationIsUnreportedAndTheDecodedSignalMatches(String container, int rate)
            throws Exception {
        Path source = aacSource(container, rate);
        Path output = directory.resolve("sortie.mkv");
        var files = new LocalBatchFiles();
        String originalSha = files.sha256(source);
        Path occupied = Files.writeString(directory.resolve("sortie existante.mkv"), "archive précédente");
        String occupiedSha = files.sha256(occupied);
        var converter = converter();

        assertThrows(FileAlreadyExistsException.class,
                () -> converter.convert(source, occupied, 95, AudioMode.COPY, ignored -> { }));
        assertInstanceOf(MkvSizeEstimate.Range.class, analyzeCopy(source, converter, files));
        var result = converter.convert(source, output, 95, AudioMode.COPY, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertTrue(result.candidateBytes() < result.sourceBytes());
        assertEquals(Optional.of("aac"), result.outputAudioCodec());
        var inputPackets = packets(source);
        var outputPackets = packets(output);
        assertFalse(inputPackets.getFirst().field("duration").isEmpty());
        assertTrue(outputPackets.getFirst().field("duration").isEmpty());
        assertEquals(packetHashes(inputPackets), packetHashes(outputPackets));
        assertEquals(pcmSignal(source, "source.pcm"), pcmSignal(output, "sortie.pcm"));
        var vmaf = VmafScorer.measure(source, output, directory, Coverage.FULL_FILE, MEDIA_TIMEOUT);
        assertEquals(100L, vmaf.frameCount());
        assertEquals(0, vmaf.measurement().score().compareTo(result.vmafScore().orElseThrow()));
        assertTrue(vmaf.measurement().score().compareTo(BigDecimal.valueOf(95)) >= 0);
        assertEquals(originalSha, files.sha256(source));
        assertEquals(occupiedSha, files.sha256(occupied));
    }

    @ParameterizedTest
    @ValueSource(ints = {32000, 44100, 48000})
    void refusesNativeMp4WhoseCopiedPacketsReintroduce1024PrimingSamplesPerChannel(int rate) throws Exception {
        Path video = video();
        Path source = ffmpeg("AAC avec amorçage.mp4", "-i", video.toString(), "-f", "lavfi", "-i", stereo(rate),
                "-t", "4", "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy", "-c:a", "aac",
                "-profile:a", "aac_low", "-b:a", "128k");
        Path candidate = encoded(source);
        var inputPackets = packets(source);
        var outputPackets = packets(candidate);
        assertEquals(packetHashes(inputPackets), packetHashes(outputPackets));
        assertTrue(inputPackets.getFirst().sideData().stream().anyMatch(side -> "1024".equals(side.get("skip_samples"))));
        assertNotEquals(inputPackets.getFirst().sideData(), outputPackets.getFirst().sideData());
        var sourcePcm = pcmSignal(source, "source.pcm");
        var copiedPcm = pcmSignal(candidate, "candidat.pcm");
        assertEquals(sourcePcm.samplesPerChannel() + 1024, copiedPcm.samplesPerChannel());
        assertNotEquals(sourcePcm.sha256(), copiedPcm.sha256());
        Path destination = directory.resolve("ne doit pas être publié.mkv");
        var files = new LocalBatchFiles();
        String originalSha = files.sha256(source);
        var converter = converter();
        assertEquals(MkvSizeEstimate.Unavailable.OUTSIDE_PROFILE, analyzeCopy(source, converter, files));
        var result = converter.convert(source, destination, 95, AudioMode.COPY, ignored -> { });

        assertFalse(result.published());
        assertEquals(Optional.of(PublicationDecision.AUDIO_COPY_NOT_VERIFIED.name()), result.rejectionCode());
        assertFalse(Files.exists(destination));
        assertEquals(originalSha, files.sha256(source));
    }

    @ParameterizedTest
    @CsvSource({"middle, 'eq(n,7)'", "tail, 'gte(n,110)'"})
    void refusesMissingPacketsInTheMiddleOrAtTheEnd(String name, String expression) throws Exception {
        Path source = aacSource("mkv", 32000);
        Path good = encoded(source);
        Path candidate = ffmpeg(name + ".mkv", "-i", good.toString(), "-map", "0:v:0", "-map", "0:a:0",
                "-c", "copy", "-bsf:a", "noise=drop='" + expression + "'");
        assertTrue(packets(candidate).size() < packets(source).size());

        assertCopyRefused(source, candidate);
    }

    @Test
    void refusesIdenticalAudioPacketsShiftedRelativeToThePicture() throws Exception {
        Path source = aacSource("mkv", 32000);
        Path good = encoded(source);
        Path candidate = ffmpeg("audio décalé.mkv", "-i", good.toString(), "-itsoffset", "0.025", "-i", good.toString(),
                "-map", "0:v:0", "-map", "1:a:0", "-c", "copy");
        var inputPackets = packets(source);
        var outputPackets = packets(candidate);
        assertEquals(packetHashes(inputPackets), packetHashes(outputPackets));
        assertEquals(inputPackets.getFirst().number("pts") + 25, outputPackets.getFirst().number("pts"));
        assertEquals(pcmSignal(source, "source.pcm"), pcmSignal(candidate, "candidat.pcm"));

        assertCopyRefused(source, candidate);
    }

    @Test
    void refusesDeclaredDurationChangesEvenWithIdenticalPayloadAndDecodedSamples() throws Exception {
        Path source = aacSource("mkv", 32000);
        Path candidate = encoded(source);
        // The source is four seconds of 32 kHz AAC with one 32 ms audio frame per packet.
        // Replace a same-size slice of the Audio TrackEntry's padding with a false 36 ms DefaultDuration.
        Path alteredSource = withDeclaredAacDuration(source);
        var alteredPackets = packets(alteredSource);
        var candidatePackets = packets(candidate);
        assertEquals(36, alteredPackets.getFirst().duration());
        assertEquals(32, candidatePackets.get(1).duration());
        assertEquals(packetHashes(alteredPackets), packetHashes(candidatePackets));
        assertEquals(pcmSignal(alteredSource, "source.pcm"), pcmSignal(candidate, "candidat.pcm"));

        assertCopyRefused(alteredSource, candidate);
    }

    @Test
    void cancellationInterruptsTheNativePcmDecode() throws Exception {
        Path source = ffmpeg("audio long.mka", "-f", "lavfi", "-i", stereo(32000), "-t", "120",
                "-c:a", "aac", "-profile:a", "aac_low", "-b:a", "128k");
        var ffmpeg = MediaExecutables.installed().ffmpeg().orElseThrow();
        var previousChildren = ProcessHandle.current().children().map(ProcessHandle::pid).toList();
        var task = new FutureTask<>(() -> AacDecodedProof.matches(source, source, directory,
                BigDecimal.ZERO, BigDecimal.ZERO, TICK, TICK, TICK, 32000, MEDIA_TIMEOUT));
        Thread worker = Thread.ofPlatform().start(task);
        try {
            long deadline = System.nanoTime() + MEDIA_TIMEOUT.toNanos();
            Optional<ProcessHandle> decoder = Optional.empty();
            while (!task.isDone() && decoder.isEmpty() && System.nanoTime() < deadline) {
                decoder = ProcessHandle.current().children()
                        .filter(child -> !previousChildren.contains(child.pid()))
                        .filter(child -> child.info().command().map(Path::of).map(Path::getFileName)
                                .filter(ffmpeg.getFileName()::equals).isPresent())
                        .findFirst();
                if (decoder.isEmpty()) {
                    Thread.sleep(2);
                }
            }
            assertTrue(decoder.isPresent(), "The PCM decoder must have been observed before cancellation");
            worker.interrupt();
            var failure = assertThrows(ExecutionException.class, () -> task.get(5, TimeUnit.SECONDS));
            assertInstanceOf(InterruptedException.class, failure.getCause());
            decoder.orElseThrow().onExit().get(5, TimeUnit.SECONDS);
            assertFalse(decoder.orElseThrow().isAlive());
            try (var files = Files.list(directory)) {
                assertFalse(files.anyMatch(file -> file.getFileName().toString().endsWith(".xml")));
            }
        } finally {
            worker.interrupt();
            worker.join(MEDIA_TIMEOUT);
        }
    }

    private void assertCopyRefused(Path source, Path candidate) throws Exception {
        Path work = Files.createDirectory(directory.resolve("contrôle"));
        var evidence = new FfmpegAv1Verifier().verify(source, candidate, work, AudioMode.COPY);
        assertEquals(PublicationDecision.AUDIO_COPY_NOT_VERIFIED,
                PublicationPolicy.assess(QualityTarget.VMAF_95, evidence));
        assertTrue(evidence.measurement().isEmpty());
    }

    private ConvertAv1 converter() {
        return new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(),
                new LocalConversionWorkspace(Optional.of(directory.resolve("état"))), new FfmpegToolsProbe());
    }

    private static MkvSizeEstimate analyzeCopy(Path source, ConvertAv1 converter, LocalBatchFiles files)
            throws IOException, InterruptedException {
        var plan = new PlanAv1Batch(files).plan(new BatchRequest(List.of(source), List.of(), Optional.empty(),
                false, "-estimée"));
        return new AnalyzeAv1Batch(converter, files).analyze(plan, 95, AudioMode.COPY, ignored -> { })
                .getFirst().analysis().orElseThrow().mkvSize();
    }

    private Path encoded(Path source) throws IOException, InterruptedException {
        Path candidate = directory.resolve("candidat.mkv");
        new FfmpegAv1Encoder().encode(source, candidate, 38, AudioMode.COPY);
        return candidate;
    }

    private Path aacSource(String container, int rate) throws IOException, InterruptedException {
        Path video = video();
        Path audio = ffmpeg("stéréo.aac", "-f", "lavfi", "-i", stereo(rate), "-t", "3.968",
                "-c:a", "aac", "-profile:a", "aac_low", "-b:a", "128k", "-f", "adts");
        String metadataOption = container.equals("mkv") ? "-write_crc32" : "-use_editlist";
        return ffmpeg("stéréo." + container, "-i", video.toString(), "-i", audio.toString(), "-map", "0:v:0", "-map", "1:a:0",
                "-c", "copy", "-bsf:a", "aac_adtstoasc", metadataOption, "0");
    }

    private Path video() throws IOException, InterruptedException {
        return ffmpeg("vidéo.mp4", "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=25", "-t", "4",
                "-vf", PICTURE, "-c:v", "libx264", "-preset", "ultrafast", "-crf", "12", "-bf", "0", "-threads", "1",
                "-pix_fmt", "yuv420p", "-color_range", "tv", "-colorspace", "bt709", "-color_trc", "bt709",
                "-color_primaries", "bt709", "-chroma_sample_location", "left", "-an");
    }

    private static String stereo(int rate) {
        return "aevalsrc=0.07*sin(2*PI*440*t)|0.04*sin(2*PI*660*t):sample_rate=" + rate;
    }

    private Path ffmpeg(String name, String... options) throws IOException, InterruptedException {
        Path output = directory.resolve(name);
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-xerror", "-n"));
        command.addAll(List.of(options));
        command.add(output.toString());
        MediaCommands.run(directory, command, MEDIA_TIMEOUT);
        return output;
    }

    private List<ProbeRows.Row> packets(Path input) throws IOException, InterruptedException {
        String xml = MediaCommands.run(directory, List.of("ffprobe", "-v", "error", "-select_streams", "a:0",
                "-show_data_hash", "SHA256", "-show_entries",
                "packet=pts,duration,data_hash:packet_side_data=side_data_type,skip_samples,discard_padding",
                "-of", "xml", "-i", input.toString()), MEDIA_TIMEOUT);
        var packets = new ArrayList<ProbeRows.Row>();
        try (var rows = new ProbeRows(xml, "packet")) {
            for (ProbeRows.Row row; (row = rows.next()) != null;) {
                packets.add(row);
            }
        }
        return List.copyOf(packets);
    }

    private static List<String> packetHashes(List<ProbeRows.Row> rows) {
        return rows.stream().map(row -> row.field("data_hash")).toList();
    }

    private PcmSignal pcmSignal(Path input, String name) throws IOException, InterruptedException {
        Path pcm = ffmpeg(name, "-i", input.toString(), "-map", "0:a:0", "-c:a", "pcm_f32le", "-f", "f32le");
        long length = Files.size(pcm);
        assertTrue(length > 0 && length % PCM_STEREO_FRAME_BYTES == 0);
        return new PcmSignal(length / PCM_STEREO_FRAME_BYTES, new LocalBatchFiles().sha256(pcm));
    }

    private Path withDeclaredAacDuration(Path source) throws IOException {
        byte[] content = Files.readAllBytes(source);
        var hex = HexFormat.of();
        byte[] audioCodecId = hex.parseHex("8685415f414143");
        int audio = find(content, 0, audioCodecId);
        byte[] voidHeader = hex.parseHex("ec01000000");
        int padding = find(content, audio + audioCodecId.length, voidHeader);
        var data = ByteBuffer.wrap(content);
        long voidLength = data.getLong(padding + 1) & 0x00ffffffffffffffL;
        assertTrue(voidLength >= 8 && padding + 9 + voidLength <= content.length);
        data.position(padding);
        data.put(hex.parseHex("23e38384")).putInt(36_000_000);
        data.put((byte) 0xec).putLong(0x0100000000000000L | (voidLength - 8));
        return Files.write(directory.resolve("durée déclarée erronée.mkv"), content);
    }

    private static int find(byte[] content, int from, byte[] pattern) {
        for (int i = from; i <= content.length - pattern.length; i++) {
            if (Arrays.equals(content, i, i + pattern.length, pattern, 0, pattern.length)) {
                return i;
            }
        }
        throw new AssertionError("The test Matroska header has no " + HexFormat.of().formatHex(pattern) + " element");
    }

    private record PcmSignal(long samplesPerChannel, String sha256) { }
}
