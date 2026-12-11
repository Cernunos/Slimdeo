// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import io.github.cernunos.slimdeo.application.EncodingToolStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FfmpegToolsProbeTest {
    @Test
    void recognizesTheExactSvtAv1EncoderName() {
        String encoders = """
                Encoders:
                 V..... = Video
                 ------
                 V....D libaom-av1    libaom AV1
                 V..... libsvtav1     SVT-AV1 (codec av1)
                """;

        assertTrue(FfmpegToolsProbe.listsFeature(encoders, "libsvtav1"));
        assertFalse(FfmpegToolsProbe.listsFeature(encoders, "libsvt"));
        assertFalse(FfmpegToolsProbe.listsFeature(encoders, "av1"));
    }

    @Test
    void recognizesTheLibvmafFilterAcrossFfmpegListFormats() {
        assertTrue(FfmpegToolsProbe.listsFeature(" ... libvmaf         VV->V   Calculate the VMAF score.\r\n",
                "libvmaf"));
        assertTrue(FfmpegToolsProbe.listsFeature(" .. libvmaf           VV->V   Calculate the VMAF score.\n",
                "libvmaf"));
    }

    @Test
    void rejectsMotionAndOtherNamesWhenLibvmafIsAbsent() {
        String filters = """
                Filters:
                 ... vmafmotion       V->V    Calculate the VMAF Motion score.
                 .. libvmaf_cuda      VV->V   Calculate the VMAF score on CUDA.
                 ... example          V->V    A description mentioning libvmaf support.
                """;

        assertFalse(FfmpegToolsProbe.listsFeature(filters, "libvmaf"));
    }

    @Test
    void reportsAnUnavailableExecutable(@TempDir Path temp) throws Exception {
        var probe = new FfmpegToolsProbe(new MediaExecutables(
                Optional.of(temp.resolve("absent-ffmpeg")), Optional.of(temp.resolve("absent-ffprobe"))));

        assertEquals(new EncodingToolStatus(Optional.empty(), Optional.empty(), false, false), probe.inspect());
    }

    @Test
    void extractsTheVersionTokenFromTheFirstLine() throws Exception {
        assertEquals("8.1.1-essentials_build-www.gyan.dev", FfmpegToolsProbe.reportedVersion("ffmpeg", """
                ffmpeg version 8.1.1-essentials_build-www.gyan.dev Copyright (c)
                built with gcc 15.2.0
                """));
        assertEquals("N-124000-gabcd", FfmpegToolsProbe.reportedVersion("ffprobe",
                "ffprobe version N-124000-gabcd Copyright (c)\r\n"));
    }

    @Test
    void rejectsAnUnrecognizedVersionReport() {
        assertThrows(IOException.class, () -> FfmpegToolsProbe.reportedVersion("ffmpeg",
                "custom wrapper\nffmpeg version 8.1.1"));
    }

    @Test
    void reportsFailureAfterStartingAnUnexpectedExecutable() {
        Path java = Path.of(ProcessHandle.current().info().command().orElseThrow());

        assertThrows(IOException.class, () -> new FfmpegToolsProbe(
                new MediaExecutables(Optional.of(java), Optional.empty())).inspect());
    }

    @Test
    @EnabledIfSystemProperty(named = "media.integration", matches = "true")
    void queriesBothInstalledToolsAndFfmpegCapabilities() throws Exception {
        var status = new FfmpegToolsProbe().inspect();

        assertTrue(status.ffmpegAvailable());
        assertTrue(status.ffprobeVersion().isPresent());
        assertTrue(status.svtAv1());
        assertTrue(status.vmaf());
    }

    @Test
    @EnabledIfSystemProperty(named = "media.integration", matches = "true")
    void canIdentifyFfprobeWhenFfmpegIsMissing() throws Exception {
        var probe = new FfmpegToolsProbe(new MediaExecutables(Optional.empty(), MediaExecutables.installed().ffprobe()));
        var status = probe.inspect();

        assertFalse(status.ffmpegAvailable());
        assertTrue(status.ffprobeVersion().isPresent());
        assertFalse(status.svtAv1());
        assertFalse(status.vmaf());
    }
}
