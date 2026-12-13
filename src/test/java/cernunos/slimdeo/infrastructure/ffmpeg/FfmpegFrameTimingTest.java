// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegFrameTiming.FrameSpan;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegFrameTiming.PreviousFrame;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FfmpegFrameTimingTest {
    private static final BigDecimal TOLERANCE = new BigDecimal("0.001");

    @Test
    void acceptsIndependentStartDurationAndEndQuantization() {
        var source = span("0.033333333333", "0.058333333333");
        var candidate = span("0.033", "0.059");

        assertTrue(candidate.matches(source, TOLERANCE));
    }

    @Test
    void acceptsOneTickBetweenBlockDurationAndTheNextTimestamp() {
        var source = span("0", "0.033333333333");
        var next = span("0.033", "0.059");

        assertTrue(new PreviousFrame(span("0", "0.032"), source).joins(next, TOLERANCE));
        assertFalse(new PreviousFrame(span("0", "0.031"), source).joins(next, TOLERANCE));
    }

    @Test
    void rejectsOppositeTimestampRoundingThatChangesTheAdjacentIntervalByTwoTicks() {
        var source = span("0.035", "0.035");
        var candidate = span("0.034", "0.036");
        var next = span("0.071", "0.050");

        assertTrue(candidate.matches(source, TOLERANCE));
        assertTrue(next.matches(span("0.070", "0.050"), TOLERANCE));
        assertFalse(new PreviousFrame(candidate, source).joins(next, TOLERANCE));
    }

    @Test
    void rejectsAnEndShiftEvenWhenStartAndDurationIndividuallyPass() {
        var source = span("0.035", "0.050");
        var candidate = span("0.036", "0.051");

        assertFalse(candidate.matches(source, TOLERANCE));
    }

    @Test
    void rejectsRepeatedCandidateTimestampsEvenWithinTheTolerance() {
        var shortFrame = span("0", "0.001");

        assertFalse(new PreviousFrame(shortFrame, shortFrame).joins(shortFrame, TOLERANCE));
    }

    private static FrameSpan span(String start, String duration) {
        return new FrameSpan(new BigDecimal(start), new BigDecimal(duration));
    }
}
