// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.batch.VideoContentProbe;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.inspection.VideoInspectionException;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;
import cernunos.slimdeo.infrastructure.ffprobe.FfprobeDiscovery;

import static cernunos.slimdeo.infrastructure.files.WindowsCloudFiles.Status.DOWNLOAD_REQUIRED;
import static cernunos.slimdeo.infrastructure.files.WindowsCloudFiles.Status.LOCAL_CLOUD_FILE;
import static cernunos.slimdeo.infrastructure.files.WindowsCloudFiles.Status.OTHER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WindowsCloudFilesTest {
    @Test
    void distinguishesRecallFromUnpinnedAndExtendedAttributes() {
        assertEquals(OTHER, WindowsCloudFiles.status(0, 0));
        assertEquals(OTHER, WindowsCloudFiles.status(0x00100000, 0));
        assertEquals(OTHER, WindowsCloudFiles.status(0x00040000, 0));
        assertEquals(OTHER, WindowsCloudFiles.status(0x00040400, 0xa000000c));
        assertEquals(OTHER, WindowsCloudFiles.status(0x00400410, 0x9000001a));
        assertEquals(LOCAL_CLOUD_FILE, WindowsCloudFiles.status(0x00100400, 0x9000601a));
        assertEquals(DOWNLOAD_REQUIRED, WindowsCloudFiles.status(0x00001000, 0));
        assertEquals(DOWNLOAD_REQUIRED, WindowsCloudFiles.status(0x00400400, 0x9000001a));
        assertEquals(DOWNLOAD_REQUIRED, WindowsCloudFiles.status(0x00040400, 0x9000f01a));
    }

    @Test
    void preservesExtendedDriveAndUncPaths() {
        assertEquals("\\\\?\\C:\\Vidéos\\Extrait.mkv", WindowsCloudFiles.extendedPath("C:\\Vidéos\\Extrait.mkv"));
        assertEquals("\\\\?\\UNC\\serveur\\partage\\clip.mkv",
                WindowsCloudFiles.extendedPath("\\\\serveur\\partage\\clip.mkv"));
        String extended = "\\\\?\\C:\\Vidéos\\clip.mkv";
        assertEquals(extended, WindowsCloudFiles.extendedPath(extended));
    }

    @Test
    @EnabledOnOs(value = OS.WINDOWS, architectures = {"amd64", "x86_64"})
    void guardsEverySourceEntryPointWithAWindowsOfflineAttribute(@TempDir Path directory) throws Exception {
        Path source = Files.writeString(directory.resolve("vidéo à télécharger.mp4"), "source");
        Path destination = directory.resolve("sortie.mkv");
        var files = new LocalBatchFiles();
        var workspace = new LocalConversionWorkspace();
        var original = files.sourceIdentity(source).orElseThrow();
        var planner = new PlanAv1Batch(files, new FfprobeDiscovery());
        var request = new BatchRequest(List.of(source), List.of(), Optional.empty(), true, "-av1");
        assertTrue(planner.plan(request).entries().getFirst().ready());
        // This exercises Win32 and the source entry points with a local flag, without a sync provider or hydration.
        setOffline(source, true);
        try {
            assertEquals(DOWNLOAD_REQUIRED, WindowsCloudFiles.status(source));
            assertEquals(Problem.SOURCE_DOWNLOAD_REQUIRED,
                    planner.plan(request).entries().getFirst().problem().orElseThrow());
            assertEquals(new VideoContentProbe.Observation(VideoContentProbe.Result.SOURCE_DOWNLOAD_REQUIRED, false),
                    new FfprobeDiscovery().probe(source));
            assertEquals(VideoInspectionException.Reason.SOURCE_DOWNLOAD_REQUIRED,
                    assertThrows(VideoInspectionException.class, () -> new Ffprobe().inspect(source)).reason());
            var status = new EncodingToolStatus(Optional.of("8.1.4"), Optional.of("8.1.4"), true, true);
            var converter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(), workspace, () -> status);
            assertEquals(ConversionPreflightException.Reason.SOURCE_DOWNLOAD_REQUIRED,
                    assertThrows(ConversionPreflightException.class,
                            () -> converter.analyze(source, original.sizeBytes(), 95, AudioMode.AUTO, status)).reason());
            assertEquals(ConversionPreflightException.Reason.SOURCE_DOWNLOAD_REQUIRED,
                    assertThrows(ConversionPreflightException.class, () -> workspace.open(source, destination)).reason());
            assertTrue(files.sourceFingerprint(source, original).isEmpty());
            assertFalse(Files.exists(destination));
        } finally {
            setOffline(source, false);
        }
        assertTrue(planner.plan(request).entries().getFirst().ready());
        assertEquals("source", Files.readString(source));
    }

    private static void setOffline(Path file, boolean offline) throws Exception {
        Path attrib = Path.of(System.getenv("SystemRoot"), "System32", "attrib.exe");
        var process = new ProcessBuilder(attrib.toString(), offline ? "+o" : "-o", file.toString())
                .redirectErrorStream(true).start();
        try {
            assertTrue(process.waitFor(10, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        } finally {
            process.destroyForcibly();
        }
    }
}
