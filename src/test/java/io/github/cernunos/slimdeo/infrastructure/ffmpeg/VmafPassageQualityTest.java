// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import io.github.cernunos.slimdeo.domain.VmafMeasurement.Coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VmafPassageQualityTest {
    @TempDir
    Path directory;

    @Test
    void reportsTheWeakestRollingWindowAndNearestRankFifthPercentile() throws Exception {
        var frames = new ArrayList<>(Collections.nCopies(24, "99.0"));
        frames.set(7, "50.129");
        frames.set(8, "70.999");
        frames.set(9, "60.333");
        frames.set(10, "49.990");

        var full = VmafScorer.read(writeLog(frames), Coverage.FULL_FILE, Optional.of(Duration.ofMillis(250)));
        var passage = full.measurement().passages().orElseThrow();

        assertEquals(new BigDecimal("95.333333"), full.measurement().score());
        assertEquals(24, full.frameCount());
        assertEquals(new BigDecimal("50.12"), passage.percentile5());
        assertEquals(new BigDecimal("57.86275"), passage.worstScore());
        assertEquals(7, passage.firstFrame());
        assertEquals(4, passage.frameCount());
        assertEquals(Duration.ofMillis(1750), passage.start());
        assertEquals(Duration.ofSeconds(1), passage.duration());
    }

    @Test
    void usesTheEntireVideoWhenItIsShorterThanTheWindow() throws Exception {
        Path log = writeLog(List.of("100", "70.009", "98", "80", "87"));

        var full = VmafScorer.read(log, Coverage.FULL_FILE, Optional.of(Duration.ofMillis(40)));
        var passage = full.measurement().passages().orElseThrow();

        assertEquals(new BigDecimal("70.00"), passage.percentile5());
        assertEquals(new BigDecimal("87.0018"), passage.worstScore());
        assertEquals(0, passage.firstFrame());
        assertEquals(5, passage.frameCount());
        assertEquals(Duration.ZERO, passage.start());
        assertEquals(Duration.ofMillis(200), passage.duration());
    }

    @Test
    void roundsOneSecondToTheNearestFrameCountAndKeepsTheEarliestTie() throws Exception {
        Path log = writeLog(Collections.nCopies(4, "90"));

        var full = VmafScorer.read(log, Coverage.FULL_FILE, Optional.of(Duration.ofMillis(400)));
        var passage = full.measurement().passages().orElseThrow();

        assertEquals(0, passage.firstFrame());
        assertEquals(3, passage.frameCount());
        assertEquals(Duration.ofMillis(1200), passage.duration());
        assertEquals(new BigDecimal("90"), passage.worstScore());
    }

    @Test
    void omitsPassagesFromExcerptsAndMeasurementsWithoutAValidatedFramePeriod() throws Exception {
        Path log = writeLog(List.of("85", "91"));

        var excerpt = VmafScorer.read(log, Coverage.EXCERPTS, Optional.of(Duration.ofMillis(40)));
        var fullWithoutPeriod = VmafScorer.read(log, Coverage.FULL_FILE, Optional.empty());

        assertTrue(excerpt.measurement().passages().isEmpty());
        assertTrue(fullWithoutPeriod.measurement().passages().isEmpty());
        assertEquals(2, excerpt.frameCount());
        assertEquals(2, fullWithoutPeriod.frameCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"NaN", "-0.1", "100.001", "1e-2147483647"})
    void rejectsInvalidFrameScoresBeforeReportingPassageQuality(String score) throws Exception {
        Path log = writeLog(List.of("99", score));

        assertThrows(IOException.class,
                () -> VmafScorer.read(log, Coverage.FULL_FILE, Optional.of(Duration.ofMillis(40))));
    }

    private Path writeLog(List<String> scores) throws IOException {
        var xml = new StringBuilder("<VMAF><frames>");
        for (int index = 0; index < scores.size(); index++) {
            xml.append("<frame frameNum=\"").append(index).append("\" vmaf=\"")
                    .append(scores.get(index)).append("\"/>");
        }
        xml.append("</frames><pooled_metrics><metric name=\"vmaf\" mean=\"95.333333\"/>")
                .append("</pooled_metrics></VMAF>");
        return Files.writeString(directory.resolve("measurement.xml"), xml);
    }
}
