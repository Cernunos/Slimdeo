// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.conversion.AnalysisBudgetExceededException;
import cernunos.slimdeo.application.conversion.ConversionFailure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BoundedSampleBudgetTest {
    @Test
    void acceptsAnAccurateSeekStartingFromANearbyKeyframe() throws Exception {
        assertEquals(75, BoundedSampleBudget.inspectWindow(report(0, 100, -1), 1_000, 3_000).expectedFrames());
    }

    @Test
    void refusesToDecodeFromADistantKeyframe() {
        assertThrows(AnalysisBudgetExceededException.class,
                () -> BoundedSampleBudget.inspectWindow(report(0, 250, -1), 7_000, 3_000));
    }

    @Test
    void refusesAnExcerptBeyondTheEndOfThePacketWindow() {
        assertThrows(AnalysisBudgetExceededException.class,
                () -> BoundedSampleBudget.inspectWindow(report(0, 99, -1), 1_000, 3_000));
    }

    @Test
    void refusesGapsInsideThePacketWindow() {
        assertThrows(AnalysisBudgetExceededException.class,
                () -> BoundedSampleBudget.inspectWindow(report(0, 101, 55), 1_000, 3_000));
    }

    @Test
    void reportsTheNativeTimeoutAsAnAnalysisBudgetLimit() {
        var timeout = ConversionFailure.operation(ConversionFailure.Reason.TIMEOUT, new IOException("timed out"));

        assertInstanceOf(AnalysisBudgetExceededException.class, new BoundedSampleBudget().classify(timeout));
    }

    @Test
    @EnabledIfSystemProperty(named = "av1.integration", matches = "true")
    void reportsExcessiveNativeOutputAsAnAnalysisBudgetLimit(@TempDir Path directory) {
        var command = List.of("ffmpeg", "-nostdin", "-v", "error", "-f", "lavfi", "-i", "color=size=1024x768:rate=1",
                "-frames:v", "1", "-threads:v", "1", "-f", "rawvideo", "-");
        var failure = assertThrows(IOException.class,
                () -> MediaCommands.runWithDiagnostics(directory, command, Duration.ofSeconds(10)));

        assertInstanceOf(AnalysisBudgetExceededException.class, new BoundedSampleBudget().classify(failure));
    }

    private static String report(long firstTimestamp, int packets, int missingPacket) {
        var report = new StringBuilder("<ffprobe><packets>");
        for (int i = 0; i < packets; i++) {
            if (i != missingPacket) {
                int order = i == 1 ? 2 : i == 2 ? 1 : i;
                report.append("<packet pts=\"").append(firstTimestamp + order * 40L)
                        .append("\" duration=\"40\" size=\"256\" flags=\"").append(i == 0 ? "K__" : "___").append("\"/>");
            }
        }
        return report.append("</packets><streams><stream time_base=\"1/1000\" start_pts=\"0\"/></streams></ffprobe>")
                .toString();
    }
}
