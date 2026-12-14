// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegQuickTimePresentationMux.Terminal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FfmpegQuickTimeTerminalTest {
    private static final Terminal EXPECTED = new Terminal(new BigDecimal("0.055"), new BigDecimal("0.050"), 3);

    @TempDir
    Path directory;

    @Test
    void adjustsOnlyTheDurationOfTheUniqueTerminalPresentation() throws Exception {
        Path report = report(100, packet(100, 25), packet(125, 30), packet(155, 8));

        assertEquals(List.of("-bsf:v:0", "setts=duration=if(eq(PTS-STARTPTS\\,55)\\,50\\,DURATION)"),
                FfmpegQuickTimeTerminal.optionsFromReport(report, EXPECTED));
    }

    @Test
    void acceptsAnAlreadyCorrectTerminalDurationWithoutAFilter() throws Exception {
        Path report = report(100, packet(100, 25), packet(125, 30), packet(155, 50));

        assertEquals(List.of(), FfmpegQuickTimeTerminal.optionsFromReport(report, EXPECTED));
    }

    @Test
    void refusesLostOrAmbiguousTerminalPresentations() throws Exception {
        var alternatives = List.of(
                report(100, packet(100, 25), packet(125, 8)),
                report(100, packet(100, 25), packet(155, 30), packet(155, 8)),
                report(100, packet(100, 25), packet(125, 22), packet(147, 8)),
                report(101, packet(100, 25), packet(125, 30), packet(155, 8)),
                report(125, packet(125, 30), packet(100, 25), packet(155, 8)));

        for (Path invalid : alternatives) {
            assertThrows(IOException.class, () -> FfmpegQuickTimeTerminal.optionsFromReport(invalid, EXPECTED));
        }
    }

    private Path report(long start, String... packets) throws IOException {
        var contents = """
                <ffprobe>
                  <packets>%s</packets>
                  <streams><stream codec_name="av1" time_base="1/1000" start_pts="%d" /></streams>
                </ffprobe>
                """.formatted(String.join("", packets), start);
        return Files.writeString(Files.createTempFile(directory, "packets-", ".xml"), contents);
    }

    private static String packet(long pts, long duration) {
        return "<packet pts=\"%d\" duration=\"%d\" />".formatted(pts, duration);
    }
}
