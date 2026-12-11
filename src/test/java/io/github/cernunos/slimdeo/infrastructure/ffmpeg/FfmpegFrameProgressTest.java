// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FfmpegFrameProgressTest {
    @Test
    void reportsOnlyFrameCountsFromCompleteProgressRecords() throws Exception {
        String output = "frame=    0\r\nprogress=continue\r\nframe=24\nout_time_us=5000000\nprogress=continue\n"
                + "frame=N/A\nprogress=continue\nprogress=continue\n"
                + "frame=" + "9".repeat(256) + "\nprogress=continue\n"
                + "frame=99\nprogress=end\nframe=100\n";
        var frames = new ArrayList<Long>();

        FfmpegFrameProgress.read(new ByteArrayInputStream(output.getBytes(StandardCharsets.US_ASCII)), frames::add);

        assertEquals(List.of(0L, 24L, 99L), frames);
    }
}
