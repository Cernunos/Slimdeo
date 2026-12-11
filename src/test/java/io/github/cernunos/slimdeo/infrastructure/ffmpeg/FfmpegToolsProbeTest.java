// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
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
        var probe = new FfmpegToolsProbe(temp.resolve("absent-ffmpeg").toString());

        assertEquals(new EncodingToolStatus(false, false, false), probe.inspect());
    }

    @Test
    void reportsFailureAfterStartingAProcess() {
        String java = ProcessHandle.current().info().command().orElseThrow();

        assertThrows(IOException.class, () -> new FfmpegToolsProbe(java).inspect());
    }

    @Test
    @EnabledIfSystemProperty(named = "media.integration", matches = "true")
    void queriesTheInstalledFfmpeg() throws Exception {
        assertTrue(new FfmpegToolsProbe().inspect().available());
    }
}
