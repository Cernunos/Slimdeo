// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipFile;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.batch.VideoContentProbe.Result;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recovery.Kind;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.application.inspection.ColorTransferConflict;
import cernunos.slimdeo.application.inspection.ColorTransferConflict.Transfer;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;
import cernunos.slimdeo.infrastructure.ffprobe.FfprobeDiscovery;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.type;
import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.indexOf;
import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.sha256;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfSystemProperty(named = "av1.integration", matches = "true")
class PixelSlowMotionIntegrationTest {
    private static final String SUPPORTED = "pixel-single-mett-slow-motion.mp4.gz.b64";
    private static final String LIMITED_SRGB_24_KHZ = "pixel-single-mett-srgb-24khz.mp4.gz.b64";
    private static final String LEADING_EDIT = "pixel-single-mett-leading-edit.mp4.gz.b64";
    private static final int TARGET = 95;
    private static final int FRAMES = 30;

    @TempDir
    Path directory;
    private TimedMetadataTestMedia media;

    @BeforeEach
    void createTestMedia() {
        media = new TimedMetadataTestMedia(directory);
    }

    @Test
    void preservesTheEditedSuffixMetadataInBothArchiveReports() throws Exception {
        Path source = media.source(LEADING_EDIT, "metadata-suffix.mp4");
        var metadata = QuickTimeTimedMetadata.read(source, TimedMetadataProfile.PIXEL_SLOW_MOTION);
        assertEquals(Map.of(3L, 14L), metadata.sampleCounts());
        var archives = FfmpegCameraTracks.addOutputOptions(new ArrayList<>(), source, directory, false);
        assertEquals(1, archives.size());
        try (var archive = new ZipFile(archives.getFirst().toFile())) {
            media.assertArchive(source, archive, QuickTimeTimedMetadata.MP4_ARCHIVE_ENTRY);
        }
    }

    @Test
    void refusesAOneTickChangeToTheLeadingEdit() throws Exception {
        Path source = media.source(LEADING_EDIT, "incorrect-leading-edit.mp4");
        byte[] bytes = Files.readAllBytes(source);
        ByteBuffer.wrap(bytes).putLong(indexOf(bytes, "elst", 0) + 12, 166);
        Files.write(source, bytes);
        assertRefusedBeforeEncoding(source, Reason.METT_SAMPLE_TIMELINE, Optional.empty());
    }

    @ParameterizedTest(name = "with initial AAC edit: {0}")
    @ValueSource(booleans = {false, true})
    void publishesTheCompleteRotatedSlowMotionWithItsAacGapAndMetadata(boolean audioEdited) throws Exception {
        Path source = media.source(SUPPORTED, "ralenti.mp4");
        if (audioEdited) {
            Files.write(source, addInitialAudioEdit(Files.readAllBytes(source), 100));
        }
        byte[] sourceDigest = sha256(source);
        assertEquals(Optional.empty(), new Ffprobe().inspect(source).details().orElseThrow().colorTransferConflict());
        var files = new LocalBatchFiles();
        var request = new BatchRequest(List.of(source), List.of(), Optional.empty(), false, "-av1").withContentSearch(true);
        var entry = new PlanAv1Batch(files, new FfprobeDiscovery()).plan(request).entries().getFirst();
        assertTrue(entry.ready(), entry::toString);
        Path destination = entry.destination().orElseThrow();
        var converter = media.converter();

        var result = converter.convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertTrue(Files.size(destination) < Files.size(source));
        assertEquals(Optional.of("aac"), result.outputAudioCodec());
        assertEquals(media.audioHash(source), media.audioHash(destination));
        assertAudioStart(source, destination, audioEdited);
        try (var archive = media.readArchive(destination)) {
            media.assertArchive(source, archive, QuickTimeTimedMetadata.MP4_ARCHIVE_ENTRY);
        }
        assertPreservedPicture(source, destination);
        assertArrayEquals(sourceDigest, sha256(source));

        byte[] outputDigest = sha256(destination);
        assertThrows(FileAlreadyExistsException.class,
                () -> converter.convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { }));
        assertArrayEquals(outputDigest, sha256(destination));
    }

    @ParameterizedTest(name = "limited-range sRGB, rotated: {0}")
    @ValueSource(booleans = {false, true})
    void publishesTheCoherentLimitedSrgbSignalWithAudioAndSynchronizedMetadata(boolean rotated) throws Exception {
        Path source = media.source(SUPPORTED, "pixel-srgb.mp4");
        byte[] sourceBytes = Files.readAllBytes(source);
        setContainerColor(sourceBytes, Transfer.SRGB, false);
        setHevcColor(sourceBytes, Transfer.SRGB, false);
        if (!rotated) {
            setIdentityVideoMatrix(sourceBytes);
        }
        Files.write(source, sourceBytes);
        byte[] sourceDigest = sha256(source);
        assertEquals(Optional.empty(), new Ffprobe().inspect(source).details().orElseThrow().colorTransferConflict());

        Path destination = directory.resolve("pixel-srgb.mkv");
        var result = media.converter().convert(source, destination, 97, AudioMode.AUTO, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertTrue(Files.size(destination) < Files.size(source));
        assertEquals(Optional.of("aac"), result.outputAudioCodec());
        assertEquals(media.audioHash(source), media.audioHash(destination));
        try (var archive = media.readArchive(destination)) {
            media.assertArchive(source, archive, QuickTimeTimedMetadata.MP4_ARCHIVE_ENTRY);
        }
        var original = FfmpegTrackLayout.read(source, directory, false).video();
        var converted = FfmpegTrackLayout.read(destination, directory, true).video();
        assertEquals(original.field(rotated ? "height" : "width"), converted.field("width"));
        assertEquals(original.field(rotated ? "width" : "height"), converted.field("height"));
        assertTrue(converted.sideData().isEmpty());
        assertEquals("tv", converted.field("color_range"));
        assertEquals("bt709", converted.field("color_primaries"));
        assertEquals("bt709", converted.field("color_space"));
        assertEquals("iec61966-2-1", converted.field("color_transfer"));
        var presentation = new QuickTimeDisplayTestMedia(directory);
        presentation.assertPresentationIntervals(source, original, destination, converted, FRAMES);
        var independent = presentation.vmaf(source, destination, FRAMES);
        assertTrue(independent.compareTo(BigDecimal.valueOf(97)) >= 0, independent::toString);
        assertArrayEquals(sourceDigest, sha256(source));
    }

    @ParameterizedTest(name = "alternate recipe, rotated: {0}")
    @ValueSource(booleans = {false, true})
    void verifiesTheAlternateRecipeWithLimitedSrgbAndTheOriginalTracks(boolean rotated) throws Exception {
        Path source = media.source(LIMITED_SRGB_24_KHZ, "pixel-recovery.mp4");
        if (!rotated) {
            byte[] changes = Files.readAllBytes(source);
            setIdentityVideoMatrix(changes);
            Files.write(source, changes);
        }
        byte[] sourceDigest = sha256(source);
        var recovery = new FfmpegAv1Encoder().prepareRecovery(source, directory, AudioMode.AUTO, VideoTreatment.PRESERVE)
                .orElseThrow();
        assertEquals(rotated ? Kind.AOM_PORTRAIT : Kind.SVT_VISUAL, recovery.kind());

        Path candidate = directory.resolve("recovery.mkv");
        recovery.encoding().encoder().encode(candidate, 23, null);
        var evidence = new FfmpegAv1Verifier().verify(source, candidate, directory, AudioMode.AUTO);

        assertEquals(FRAMES, evidence.measurement().orElseThrow().frameCount().orElseThrow());
        assertEquals(Coverage.FULL_FILE, evidence.measurement().orElseThrow().coverage());
        assertEquals(FRAMES, evidence.chroma().orElseThrow().frameCount());
        assertTrue(evidence.mediaChecks().values().stream().allMatch(CheckResult.PASSED::equals), evidence::toString);
        assertEquals("left", FfmpegTrackLayout.read(candidate, directory, true).video().field("chroma_location"));
        assertEquals(media.audioHash(source), media.audioHash(candidate));
        assertArrayEquals(sourceDigest, sha256(source));
    }

    @Test
    void publishes24KilohertzAacWithItsOriginalRelativeClock() throws Exception {
        Path source = media.source(LIMITED_SRGB_24_KHZ, "pixel-srgb-24khz.mp4");
        byte[] sourceBytes = Files.readAllBytes(source);
        setIdentityVideoMatrix(sourceBytes);
        Files.write(source, addInitialAudioEdit(sourceBytes, 77));
        byte[] sourceDigest = sha256(source);
        assertEquals(Result.VIDEO, new FfprobeDiscovery().probe(source).result());
        var originalAudio = FfmpegTrackLayout.read(source, directory, false).audio().orElseThrow();
        assertEquals("77", originalAudio.field("start_pts"));

        Path destination = directory.resolve("pixel-srgb-24khz.mkv");
        var result = media.converter().convert(source, destination, TARGET, AudioMode.AUTO, ignored -> { });

        assertTrue(result.published(), result::toString);
        assertEquals(FRAMES, result.publicationReceipt().orElseThrow().measuredFrames());
        assertTrue(Files.size(destination) < Files.size(source));
        assertEquals(Optional.of("aac"), result.outputAudioCodec());
        var convertedAudio = FfmpegTrackLayout.read(destination, directory, true).audio().orElseThrow();
        assertEquals("24000", convertedAudio.field("sample_rate"));
        assertEquals(media.audioHash(source), media.audioHash(destination));
        var relativeDifference = relativeAudioStart(source, false).subtract(relativeAudioStart(destination, true)).abs();
        assertTrue(relativeDifference.compareTo(new BigDecimal("0.001")) <= 0, relativeDifference::toPlainString);
        try (var archive = media.readArchive(destination)) {
            media.assertArchive(source, archive, QuickTimeTimedMetadata.MP4_ARCHIVE_ENTRY);
        }

        Path shifted = directory.resolve("shifted-audio.mkv");
        media.ffmpeg("-copyts", "-i", destination.toString(), "-itsoffset", "0.025", "-i", destination.toString(),
                "-map", "0:v:0", "-map", "1:a:0", "-map", "0:t", "-c", "copy", shifted.toString());
        assertEquals(media.audioHash(source), media.audioHash(shifted));
        var evidence = new FfmpegAv1Verifier().verify(source, shifted, directory, AudioMode.AUTO);
        assertEquals(PublicationDecision.AUDIO_COPY_NOT_VERIFIED, PublicationPolicy.assess(QualityTarget.VMAF_95, evidence));
        assertTrue(evidence.measurement().isEmpty());
        assertArrayEquals(sourceDigest, sha256(source));
    }

    private void assertAudioStart(Path source, Path destination, boolean audioEdited) throws Exception {
        BigDecimal expected = new BigDecimal(audioEdited ? "0.010000000" : "0.000000000");
        assertEquals(expected, relativeAudioStart(source, false));
        assertEquals(expected, relativeAudioStart(destination, true));
    }

    private BigDecimal relativeAudioStart(Path source, boolean output) throws Exception {
        var tracks = FfmpegTrackLayout.read(source, directory, output);
        var audio = tracks.audio().orElseThrow();
        var video = tracks.video();
        return FfmpegTimestamps.time(audio.number("start_pts"), FfmpegTimestamps.timeBase(audio))
                .subtract(FfmpegTimestamps.time(video.number("start_pts"), FfmpegTimestamps.timeBase(video)))
                .setScale(9, RoundingMode.HALF_UP);
    }

    private void assertPreservedPicture(Path source, Path destination) throws Exception {
        var original = FfmpegTrackLayout.read(source, directory, false).video();
        var converted = FfmpegTrackLayout.read(destination, directory, true).video();
        assertEquals(original.field("width"), converted.field("height"));
        assertEquals(original.field("height"), converted.field("width"));
        assertEquals("pc", converted.field("color_range"));
        assertEquals("bt709", converted.field("color_transfer"));
        assertTrue(converted.sideData().isEmpty());
        var presentation = new QuickTimeDisplayTestMedia(directory);
        presentation.assertPresentationIntervals(source, original, destination, converted, FRAMES);
        var independent = presentation.vmaf(source, destination, FRAMES);
        assertTrue(independent.compareTo(BigDecimal.valueOf(TARGET)) >= 0, independent::toString);
        var evidence = new FfmpegAv1Verifier().verify(source, destination, Files.createDirectory(directory.resolve("proof")),
                AudioMode.AUTO);
        assertEquals(PublicationDecision.ELIGIBLE, PublicationPolicy.assess(QualityTarget.VMAF_95, evidence));
        assertEquals(Coverage.FULL_FILE, evidence.measurement().orElseThrow().coverage());
        assertEquals(FRAMES, evidence.measurement().orElseThrow().frameCount().orElseThrow());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("outsideProfile")
    void refusesTheUnsupportedVariantBeforeEncoding(Variant variant) throws Exception {
        Path source = media.source(variant.resource(), variant.name() + ".mp4");
        byte[] bytes = Files.readAllBytes(source);
        variant.mutate().accept(bytes);
        Files.write(source, bytes);
        assertRefusedBeforeEncoding(source, variant.reason(), Optional.empty());
    }

    @ParameterizedTest(name = "container {0}, bitstream {1}, full range {2}")
    @CsvSource({"BT709, SRGB, false", "SRGB, BT709, true"})
    void explainsAnExplicitTransferConflictInTheInspectorAndDuringConversion(Transfer container, Transfer bitstream,
                                                                             boolean fullRange) throws Exception {
        Path source = media.source(SUPPORTED, "transfer-conflict.mp4");
        byte[] bytes = Files.readAllBytes(source);
        setContainerColor(bytes, container, fullRange);
        setHevcColor(bytes, bitstream, fullRange);
        Files.write(source, bytes);

        assertRefusedBeforeEncoding(source, Reason.MP4_TRANSFER_CONFLICT,
                Optional.of(new ColorTransferConflict(container, bitstream)));
    }

    private void assertRefusedBeforeEncoding(Path source, Reason reason, Optional<ColorTransferConflict> expected) throws Exception {
        byte[] digest = sha256(source);
        var observed = new Ffprobe().inspect(source).details().orElseThrow().colorTransferConflict();
        assertEquals(expected, observed);
        Path destination = directory.resolve("unqualified.mkv");
        var reached = EnumSet.noneOf(ConversionStage.class);

        var failure = assertThrows(UnsupportedSourceException.class,
                () -> media.converter().convert(source, destination, TARGET, AudioMode.AUTO, reached::add));

        assertEquals(reason, failure.reason(), failure::toString);
        assertFalse(reached.contains(ConversionStage.ENCODING));
        assertFalse(Files.exists(destination));
        assertArrayEquals(digest, sha256(source));
    }

    private static Stream<Variant> outsideProfile() {
        return Stream.of(new Variant("between-frame-drift", Reason.METT_SAMPLE_TIMELINE, PixelSlowMotionIntegrationTest::drift),
                new Variant("unknown-mime", Reason.ADDITIONAL_TRACK, PixelSlowMotionIntegrationTest::unknownMime),
                new Variant("non-orthogonal-display", Reason.MP4_DISPLAY_MATRIX, PixelSlowMotionIntegrationTest::skew),
                new Variant("conflicting-colour-range", Reason.MP4_COLOR_DECLARATION,
                        bytes -> setContainerColor(bytes, Transfer.BT709, false)),
                new Variant("coherent-limited-range", Reason.MP4_COLOR_DECLARATION, bytes -> {
                    setContainerColor(bytes, Transfer.BT709, false);
                    setHevcColor(bytes, Transfer.BT709, false);
                }),
                new Variant("missing-container-colour", Reason.MP4_COLOR_DECLARATION, bytes ->
                        ByteBuffer.wrap(bytes).putInt(indexOf(bytes, "colr", 0), type("free"))),
                new Variant("srgb-missing-container-colour", Reason.MP4_COLOR_DECLARATION, bytes -> {
                    setHevcColor(bytes, Transfer.SRGB, false);
                    ByteBuffer.wrap(bytes).putInt(indexOf(bytes, "colr", 0), type("free"));
                }),
                new Variant("srgb-conflicting-range", Reason.MP4_COLOR_DECLARATION, bytes -> {
                    setContainerColor(bytes, Transfer.SRGB, false);
                    setHevcColor(bytes, Transfer.SRGB, true);
                }),
                new Variant("missing-terminal-sample", "pixel-single-mett-missing-sample.mp4.gz.b64",
                        Reason.METT_SAMPLE_TIMELINE, ignored -> { }));
    }

    private static void drift(byte[] bytes) {
        int stts = indexOf(bytes, "stts", indexOf(bytes, "mett", 0));
        var table = ByteBuffer.wrap(bytes);
        // Move only the second sample's start. The beginning and end of the stream still match.
        table.putInt(stts + 16, table.getInt(stts + 16) + 10);
        table.putInt(stts + 24, table.getInt(stts + 24) - 10);
    }

    private static void unknownMime(byte[] bytes) {
        int first = indexOf(bytes, "application/meta", 0);
        int second = indexOf(bytes, "application/meta", first + 1);
        byte[] replacement = "application/beta".getBytes(StandardCharsets.US_ASCII);
        for (int index : new int[]{first, second}) {
            System.arraycopy(replacement, 0, bytes, index, replacement.length);
        }
    }

    private static void skew(byte[] bytes) {
        ByteBuffer.wrap(bytes).putInt(videoMatrix(bytes), 1);
    }

    private static void setIdentityVideoMatrix(byte[] bytes) {
        var matrix = ByteBuffer.wrap(bytes).position(videoMatrix(bytes)).asIntBuffer();
        matrix.put(new int[]{1 << 16, 0, 0, 0, 1 << 16, 0, 0, 0, 1 << 30});
    }

    private static int videoMatrix(byte[] bytes) {
        int metadata = indexOf(bytes, "tkhd", 0);
        int audio = indexOf(bytes, "tkhd", metadata + 4);
        return indexOf(bytes, "tkhd", audio + 4) + 44;
    }

    private static void setContainerColor(byte[] bytes, Transfer transfer, boolean fullRange) {
        int colour = indexOf(bytes, "nclx", 0);
        ByteBuffer.wrap(bytes).putShort(colour + 6, (short) transfer.cicp())
                .put(colour + 10, (byte) (fullRange ? 0x80 : 0));
    }

    private static void setHevcColor(byte[] bytes, Transfer transfer, boolean fullRange) {
        var data = ByteBuffer.wrap(bytes);
        int vps = indexOf(bytes, "hvcC", 0) + 4 + 23;
        assertEquals(32, bytes[vps] & 63);
        assertEquals(1, data.getShort(vps + 1));
        int sps = vps + 5 + Short.toUnsignedInt(data.getShort(vps + 3));
        assertEquals(33, bytes[sps] & 63);
        int vui = sps + 5 + 28;
        // The fixture SPS range bit is 205 and transfer starts at 215 before three emulation-prevention bytes.
        assertEquals(0x6e020202, data.getInt(vui));
        data.put(vui, (byte) (fullRange ? 0x6e : 0x6a));
        data.put(vui + 2, (byte) (transfer.cicp() << 1));
    }

    private static byte[] addInitialAudioEdit(byte[] bytes, int offset) {
        var source = ByteBuffer.wrap(bytes);
        int movie = indexOf(bytes, "moov", 0);
        int movieHeader = indexOf(bytes, "mvhd", movie);
        int firstTrack = indexOf(bytes, "trak", movieHeader);
        int audioTrack = indexOf(bytes, "trak", firstTrack + 4);
        int audioHeader = indexOf(bytes, "tkhd", audioTrack);
        assertEquals(type("soun"), source.getInt(indexOf(bytes, "hdlr", audioHeader) + 12));
        int duration = source.getInt(audioHeader + 24);
        int nextBox = audioHeader - 4 + source.getInt(audioHeader - 4);
        assertEquals(type("mdia"), source.getInt(nextBox + 4));
        // An empty edit followed by the complete AAC track. The media data precedes the movie box.
        var edit = ByteBuffer.allocate(48).putInt(48).putInt(type("edts")).putInt(40).putInt(type("elst"))
                .putInt(0).putInt(2).putInt(offset).putInt(-1).putInt(1 << 16)
                .putInt(duration).putInt(0).putInt(1 << 16).array();
        source.putInt(movie - 4, source.getInt(movie - 4) + edit.length);
        source.putInt(audioTrack - 4, source.getInt(audioTrack - 4) + edit.length);
        source.putInt(audioHeader + 24, duration + offset);
        return ByteBuffer.allocate(bytes.length + edit.length).put(bytes, 0, nextBox).put(edit)
                .put(bytes, nextBox, bytes.length - nextBox).array();
    }

    private record Variant(String name, String resource, Reason reason, Consumer<byte[]> mutate) {
        Variant(String name, Reason reason, Consumer<byte[]> mutate) {
            this(name, SUPPORTED, reason, mutate);
        }

        @Override
        public String toString() {
            return name;
        }
    }
}
