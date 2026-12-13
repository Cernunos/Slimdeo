// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.files.DestinationSpace.Target;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import cernunos.slimdeo.infrastructure.files.LocalDestinationSpace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Use tools/qualify_disk_space_linux.sh to supply two isolated, capacity-limited volumes. */
@EnabledOnOs(OS.LINUX)
@EnabledIfSystemProperty(named = "slimdeo.disk.testRoot", matches = ".+")
class LinuxDiskSpaceIntegrationTest {
    private static final long VOLUME_BYTES = 2L * 1024 * 1024;
    private static final String VOLUME_NAME = "slimdeo-disk-qualification";

    @TempDir
    Path directory;

    @Test
    void groupsDestinationsByActualVolumeAndKeepsAnUnavailableRootUnknown() throws Exception {
        Path first = Files.createTempDirectory(volume("a"), "first-");
        Path peer = Files.createTempDirectory(volume("a"), "peer-");
        Path different = Files.createTempDirectory(volume("b"), "other-");
        Path missing = different.resolve("dossier indisponible");
        Path redirected = Files.createSymbolicLink(peer.resolve("redirigé"), different);
        var target = new Target(first, first.resolve("résultat.mkv"));
        var sameVolume = new Target(peer, peer.resolve("futur/dossier/résultat.mkv"));
        var otherVolume = new Target(different, different.resolve("résultat.mkv"));
        var unavailable = new Target(missing, missing.resolve("résultat.mkv"));
        var link = new Target(peer, redirected.resolve("résultat.mkv"));

        var observed = new LocalDestinationSpace().observe(List.of(target, sameVolume, otherVolume, unavailable, link));

        assertEquals(observed.get(target).volume(), observed.get(sameVolume).volume());
        assertNotEquals(observed.get(target).volume(), observed.get(otherVolume).volume());
        assertEquals(OptionalLong.of(Files.getFileStore(first).getUsableSpace()), observed.get(target).usableBytes());
        assertEquals(OptionalLong.of(Files.getFileStore(different).getUsableSpace()), observed.get(otherVolume).usableBytes());
        assertFalse(observed.containsKey(unavailable));
        assertFalse(observed.containsKey(link));
        assertTrue(Files.notExists(missing));
        assertTrue(Files.notExists(peer.resolve("futur")));
        System.out.printf("Distinct %s mounts, equal native labels %s, free bytes %d and %d%n",
                Files.getFileStore(first).type(), Files.getFileStore(first).name(),
                observed.get(target).usableBytes().orElseThrow(), observed.get(otherVolume).usableBytes().orElseThrow());
    }

    @Test
    @EnabledIfSystemProperty(named = "av1.integration", matches = "true")
    void checksSpaceAgainAtLaunchAndPublishesOnlyAfterTheVolumeIsReleased() throws Exception {
        Path source = source();
        Path first = Files.createTempDirectory(volume("a"), "pressure-");
        Path different = Files.createTempDirectory(volume("b"), "unaffected-");
        Path occupied = Files.writeString(first.resolve("ancienne sortie.mkv"), "export antérieur à conserver");
        Path destination = first.resolve("nouvelle sortie.mkv");
        var files = new LocalBatchFiles();
        String sourceHash = files.sha256(source);
        String occupiedHash = files.sha256(occupied);
        var converter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(),
                new LocalConversionWorkspace(), new FfmpegToolsProbe());
        var disk = new LocalDestinationSpace();
        var target = new Target(first, destination);
        var otherTarget = new Target(different, different.resolve("autre destination.mkv"));
        var targets = List.of(target, otherTarget);
        var before = disk.observe(targets);
        long free = before.get(target).usableBytes().orElseThrow();
        long block = Files.getFileStore(first).getBlockSize();
        assertTrue(free > block);
        Path pressure = allocate(first.resolve("pressure.bin"), free - block);
        Path lastBlock = first.resolve("last-block.bin");
        try {
            var nearFull = disk.observe(targets);
            assertEquals(OptionalLong.of(block), nearFull.get(target).usableBytes());
            assertEquals(before.get(otherTarget).usableBytes(), nearFull.get(otherTarget).usableBytes());
            var writeFailure = assertThrows(ConversionPreflightException.class,
                    () -> converter.convert(source, destination, 97, ignored -> { }));
            assertEquals(Reason.INSUFFICIENT_SPACE, writeFailure.reason());
            assertTrue(writeFailure.getCause() instanceof IOException);
            assertEntries(first, occupied, pressure);
            assertEquals(OptionalLong.of(block), disk.observe(targets).get(target).usableBytes());
            System.out.printf("Conversion with one free block: %s%n", writeFailure);

            allocate(lastBlock, block);
            assertEquals(OptionalLong.of(0), disk.observe(targets).get(target).usableBytes());

            var failure = assertThrows(ConversionPreflightException.class,
                    () -> converter.convert(source, destination, 97, ignored -> { }));
            assertEquals(Reason.INSUFFICIENT_SPACE, failure.reason());
            assertThrows(FileAlreadyExistsException.class,
                    () -> converter.convert(source, occupied, 97, ignored -> { }));
            assertEntries(first, occupied, pressure, lastBlock);
            assertEquals(sourceHash, files.sha256(source));
            assertEquals(occupiedHash, files.sha256(occupied));
        } finally {
            Files.deleteIfExists(lastBlock);
            Files.deleteIfExists(pressure);
        }

        assertEquals(OptionalLong.of(free), disk.observe(targets).get(target).usableBytes());
        var observedStages = new ArrayList<ConversionStage>();
        try {
            assertThrows(InterruptedException.class, () -> converter.convert(source, destination, 97, stage -> {
                observedStages.add(stage);
                if (stage == ConversionStage.VERIFYING) {
                    Thread.currentThread().interrupt();
                }
            }));
        } finally {
            Thread.interrupted();
        }
        assertEquals(ConversionStage.VERIFYING, observedStages.getLast());
        assertEntries(first, occupied);
        assertEquals(OptionalLong.of(free), disk.observe(targets).get(target).usableBytes());
        assertEquals(sourceHash, files.sha256(source));
        assertEquals(occupiedHash, files.sha256(occupied));
        var report = converter.convert(source, destination, 97, ignored -> { });
        assertTrue(report.published());
        assertTrue(report.candidateBytes() < report.sourceBytes());
        var score = VmafScorer.measure(source, destination, directory, Coverage.FULL_FILE, Duration.ofMinutes(1));
        assertEquals(100L, score.frameCount());
        assertEquals(0, score.measurement().score().compareTo(report.vmafScore().orElseThrow()));
        assertTrue(score.measurement().score().compareTo(BigDecimal.valueOf(97)) >= 0);
        assertEquals(sourceHash, files.sha256(source));
        assertEquals(occupiedHash, files.sha256(occupied));
        assertEntries(first, occupied, destination);
        System.out.printf("Free bytes %d, then %d, then 0, then %d; publication %d/%d bytes, VMAF %s, SHA-256 %s%n",
                free, block, free, report.candidateBytes(), report.sourceBytes(), score.measurement().score(),
                files.sha256(destination));
    }

    private Path source() throws IOException, InterruptedException {
        Path source = directory.resolve("Été de test.mp4");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n", "-f", "lavfi", "-i",
                "testsrc2=size=320x180:rate=25", "-t", "4", "-vf",
                "setparams=range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709,setsar=1",
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "12", "-bf", "0", "-threads", "1",
                "-pix_fmt", "yuv420p", "-color_range", "tv", "-colorspace", "bt709", "-color_trc", "bt709",
                "-color_primaries", "bt709", "-chroma_sample_location", "left", "-an", source.toString()),
                Duration.ofSeconds(30));
        return source;
    }

    private static Path volume(String name) throws IOException {
        Path volume = Path.of(System.getProperty("slimdeo.disk.testRoot")).resolve(name);
        var store = Files.getFileStore(volume);
        assertEquals("tmpfs", store.type());
        assertEquals(VOLUME_NAME, store.name());
        assertEquals(VOLUME_BYTES, store.getTotalSpace());
        assertNotEquals(store, Files.getFileStore(volume.getParent()));
        return volume;
    }

    private static Path allocate(Path file, long bytes) throws IOException {
        assertTrue(bytes > 0 && bytes <= VOLUME_BYTES);
        return Files.write(file, new byte[Math.toIntExact(bytes)], CREATE_NEW);
    }

    private static void assertEntries(Path directory, Path... entries) throws IOException {
        try (var contents = Files.list(directory)) {
            assertEquals(List.of(entries).stream().sorted().toList(), contents.sorted().toList());
        }
    }
}
