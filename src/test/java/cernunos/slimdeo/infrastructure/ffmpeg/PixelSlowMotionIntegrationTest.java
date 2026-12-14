// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.PublicationDecision;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.ffprobe.FfprobeDiscovery;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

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
    void publishesTheCompleteRotatedSlowMotionWithItsAacGapAndMetadata() throws Exception {
        Path source = media.source(SUPPORTED, "ralenti.mp4");
        byte[] sourceDigest = sha256(source);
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
        byte[] digest = sha256(source);
        Path destination = directory.resolve("unqualified.mkv");
        var reached = EnumSet.noneOf(ConversionStage.class);

        var failure = assertThrows(UnsupportedSourceException.class,
                () -> media.converter().convert(source, destination, TARGET, AudioMode.AUTO, reached::add));

        assertEquals(variant.reason(), failure.reason(), failure::toString);
        assertFalse(reached.contains(ConversionStage.ENCODING));
        assertFalse(Files.exists(destination));
        assertArrayEquals(digest, sha256(source));
    }

    private static Stream<Variant> outsideProfile() {
        return Stream.of(new Variant("between-frame-drift", Reason.METT_SAMPLE_TIMELINE, PixelSlowMotionIntegrationTest::drift),
                new Variant("unknown-mime", Reason.ADDITIONAL_TRACK, PixelSlowMotionIntegrationTest::unknownMime),
                new Variant("non-orthogonal-display", Reason.MP4_DISPLAY_MATRIX, PixelSlowMotionIntegrationTest::skew),
                new Variant("conflicting-colour-transfer", Reason.MP4_COLOR_DECLARATION, PixelSlowMotionIntegrationTest::conflict),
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
        int metadata = indexOf(bytes, "tkhd", 0);
        int audio = indexOf(bytes, "tkhd", metadata + 4);
        int video = indexOf(bytes, "tkhd", audio + 4);
        ByteBuffer.wrap(bytes).putInt(video + 44, 1);
    }

    private static void conflict(byte[] bytes) {
        int colour = indexOf(bytes, "nclx", 0);
        // Only the container says sRGB. The HEVC VUI continues to signal BT.709.
        ByteBuffer.wrap(bytes).putShort(colour + 6, (short) 13);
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
