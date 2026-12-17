// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegFrameTiming.FrameSpan;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegFrameTiming.MatroskaDefaultDuration;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegFrameTiming.PresentationDuration;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegFrameTiming.PreviousFrame;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FfmpegFrameTimingTest {
    private static final BigDecimal TOLERANCE = new BigDecimal("0.001");
    private static final PresentationDuration ORDINARY = new PresentationDuration(false, Optional.empty());
    private static final PresentationDuration PIXEL = new PresentationDuration(true, Optional.empty());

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
    void provesAnInteriorPixelIntervalAgainstTheNextTimestamp() {
        var source = span("0.597866666667", "0.034277777778");
        var candidate = span("0.598", "0.033");
        var nextSource = span("0.632144444445", "0.033333333333");
        var previous = Optional.of(new PreviousFrame(candidate, source));

        assertTrue(FfmpegFrameTiming.matchesCandidateSpan(Optional.of(candidate), source, Optional.empty(), TOLERANCE, true, PIXEL));
        assertFalse(FfmpegFrameTiming.matchesCandidateSpan(Optional.of(candidate), source, Optional.empty(), TOLERANCE, true, ORDINARY));
        assertTrue(FfmpegFrameTiming.matchesCandidateSpan(Optional.of(span("0.632", "0.033")),
                nextSource, previous, TOLERANCE, true, PIXEL));
        assertFalse(FfmpegFrameTiming.matchesCandidateSpan(Optional.of(span("0.633", "0.033")),
                nextSource, previous, TOLERANCE, true, PIXEL));
    }

    @Test
    void rejectsRepeatedCandidateTimestampsEvenWithinTheTolerance() {
        var shortFrame = span("0", "0.001");

        assertFalse(new PreviousFrame(shortFrame, shortFrame).joins(shortFrame, TOLERANCE));
    }

    @Test
    void acceptsThePixelDefaultDurationOnlyWhenTheNextTimestampProvesTheSourceInterval() throws Exception {
        var nominal = Optional.of(MatroskaDefaultDuration.fromAverageFrameRate("21917/368", TOLERANCE));
        var source = span("40.429411111111", "0.017144444444");
        var nextSource = span("40.446555555555", "0.016666666667");
        var candidate = span("40.429", "0.016");
        var next = Optional.of(span("40.447", "0.016"));
        var previous = Optional.of(new PreviousFrame(candidate, source));
        var pixelNominal = new PresentationDuration(true, nominal);

        assertFalse(FfmpegFrameTiming.matchesCandidateSpan(next, nextSource, previous, TOLERANCE, true, PIXEL));
        assertTrue(FfmpegFrameTiming.matchesCandidateSpan(next, nextSource, previous, TOLERANCE, true, pixelNominal));
        assertFalse(FfmpegFrameTiming.matchesCandidateSpan(Optional.of(span("40.448", "0.016")), nextSource,
                previous, TOLERANCE, true, pixelNominal));
        assertFalse(new PreviousFrame(candidate, source).joins(candidate, TOLERANCE, nominal));

        var unexpected = new PreviousFrame(span("40.429", "0.015"), source);
        assertFalse(unexpected.joins(next.orElseThrow(), TOLERANCE, nominal));
        var outsideDefault = new PreviousFrame(span("40.429", "0.016"), span(source.start().toString(), "0.019"));
        assertFalse(outsideDefault.joins(next.orElseThrow(), TOLERANCE, nominal));
        assertFalse(FfmpegFrameTiming.matchesCandidateSpan(Optional.of(span("40.447", "0.014")), nextSource,
                previous, TOLERANCE, false, pixelNominal));
    }

    @Test
    void acceptsOnlyAnInteriorPortraitDefaultProvenByTheNextTimestamp() throws Exception {
        var nominal = Optional.of(MatroskaDefaultDuration.fromAverageFrameRate("3996/67", TOLERANCE));
        var portrait = new PresentationDuration(false, nominal);
        var source = span("0.050300000000", "0.016766666667");
        var candidate = span("0.050", "0.016");
        var nextSource = span("0.067066666667", "0.016766666667");
        var previous = Optional.of(new PreviousFrame(candidate, source));

        assertTrue(FfmpegFrameTiming.matchesCandidateSpan(Optional.of(candidate), source, Optional.empty(),
                TOLERANCE, true, portrait));
        assertTrue(FfmpegFrameTiming.matchesCandidateSpan(Optional.of(span("0.067", "0.016")), nextSource, previous,
                TOLERANCE, true, portrait));
        assertFalse(FfmpegFrameTiming.matchesCandidateSpan(Optional.of(span("0.068", "0.016")), nextSource, previous,
                TOLERANCE, true, portrait));
        assertFalse(FfmpegFrameTiming.matchesCandidateSpan(Optional.of(span("0.050", "0.015")), source,
                Optional.empty(), TOLERANCE, true, portrait));
        assertFalse(FfmpegFrameTiming.matchesCandidateSpan(Optional.of(candidate), source, Optional.empty(),
                TOLERANCE, false, portrait));
    }

    private static FrameSpan span(String start, String duration) {
        return new FrameSpan(new BigDecimal(start), new BigDecimal(duration));
    }
}
