// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.infrastructure.ffmpeg.QuickTimeVideoTimeline.Frame;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuickTimeVideoTimelineTest {
    private static final QuickTimeDisplay DISPLAY = new QuickTimeDisplay(1440, 1080, 50, 50, 66, 66, -90,
            List.of(0, 65536, 0, -65536, 0, 0, 70778880, 0, 1073741824), false);
    private static final QuickTimeDisplay PORTRAIT_MP4 = new QuickTimeDisplay(1920, 1080, 0, 0, 0, 0, 90,
            Mp4Display.COUNTERCLOCKWISE_MATRIX, true);
    private static final byte[] ABSENT = new byte[0];
    private static final int CLOCK = 600;
    private static final int[] DURATIONS = {20, 35, 30};

    @TempDir
    Path directory;

    @Test
    void retainsTheLastDisplayedSamplesOwnDurationWithoutAnEdit() throws Exception {
        var timeline = QuickTimeVideoTimeline.inspect(movie(DURATIONS, ABSENT, ABSENT, ABSENT), DISPLAY).orElseThrow();
        assertEquals(0, timeline.origin());
        assertEquals(CLOCK, timeline.timescale());
        assertEquals(List.of(new Frame(0, 20, 20), new Frame(20, 35, 35), new Frame(55, 30, 30)), timeline.frames());
    }

    @Test
    void reconcilesThePortraitMp4TerminalPresentationAndKeepsTheDecodeIntervals() throws Exception {
        byte[] sizes = atom("stsz", ints(0, 128, 3));
        byte[] times = runs("stts", 0, new int[] {3428, 3000, 3000});
        var source = movieWithClocks(sizes, times, 1000, 90_000, 9426, ABSENT);
        var timeline = QuickTimeVideoTimeline.inspect(source, PORTRAIT_MP4).orElseThrow();
        assertEquals(List.of(new Frame(0, 3428, 3428), new Frame(3428, 3000, 3000),
                new Frame(6428, 2998, 3000)), timeline.frames());
        var terminal = timeline.frames().getLast();
        assertTrue(terminal.matchesDecodedDuration(3000, true));
        assertTrue(terminal.matchesDecodedDuration(2998, true));
        assertFalse(terminal.matchesDecodedDuration(2999, true));
        assertFalse(terminal.matchesDecodedDuration(2998, false));
    }

    @Test
    void refusesToHideTheOnlyTicksOfTheFinalPortraitMp4Frame() throws Exception {
        byte[] sizes = atom("stsz", ints(0, 128, 3));
        byte[] times = runs("stts", 0, new int[] {3428, 3000, 2});
        var source = movieWithClocks(sizes, times, 1000, 90_000, 6428, ABSENT);
        var refusal = assertThrows(UnsupportedSourceException.class,
                () -> QuickTimeVideoTimeline.inspect(source, PORTRAIT_MP4));
        assertEquals(Reason.QUICKTIME_VIDEO_TIMELINE_DURATION, refusal.reason());
    }

    @Test
    void reconstructsAppleSignedOffsetsAndKeepsDecodeDurationDistinctFromDisplayDuration() throws Exception {
        int[] decode = {35, 30, 20};
        var source = movie(decode, offsets(0, 0, 15, -45), composition(45, -45, 15, 0, 80), edit(80, 0));
        var timeline = QuickTimeVideoTimeline.inspect(source, DISPLAY).orElseThrow();
        assertEquals(List.of(new Frame(0, 20, 35), new Frame(20, 30, 20), new Frame(50, 30, 30)), timeline.frames());
    }

    @Test
    void acceptsSignedVersionOneAndUnsignedOffsetsWithAFullMediaEdit() throws Exception {
        var signed = movie(new int[] {30, 35, 20}, offsets(1, 0, 25, -35), ABSENT, edit(90, 0));
        var corrected = QuickTimeVideoTimeline.inspect(signed, DISPLAY).orElseThrow();
        assertEquals(List.of(new Frame(0, 30, 30), new Frame(30, 25, 20), new Frame(55, 35, 35)), corrected.frames());

        var unsigned = movie(DURATIONS, offsets(0, 15, 15, 15), ABSENT, edit(85, 15));
        assertEquals(0, QuickTimeVideoTimeline.inspect(unsigned, DISPLAY).orElseThrow().origin());
    }

    @Test
    void leavesConstantCadenceAndOneTickJitterOnTheExistingPath() throws Exception {
        var legacyEdit = atom("edts", atom("elst", ints(0, 2, 1, -1, 65536, 60, 0, 65536)));
        assertTrue(QuickTimeVideoTimeline.inspect(movie(new int[] {10, 10, 10}, ABSENT, ABSENT, legacyEdit),
                DISPLAY).isEmpty());
        assertTrue(QuickTimeVideoTimeline.inspect(movie(new int[] {20, 21, 20}, ABSENT, ABSENT, ABSENT),
                DISPLAY).isEmpty());
        assertTrue(QuickTimeVideoTimeline.inspect(directory.resolve("absent.mov"), null).isEmpty());
    }

    @Test
    void provesFractionalCadenceWithEvenTiesAndReorderedDecodeDurations() throws Exception {
        int[] decode = fractionalDurations(92, 23, 72);
        int[] compositionOffsets = new int[decode.length];
        compositionOffsets[23] = 21;
        compositionOffsets[24] = -21;
        compositionOffsets[71] = 20;
        compositionOffsets[72] = -20;
        var source = movie(decode, offsets(0, compositionOffsets), composition(21, -21, 21, 0, 1842), edit(1842, 0));
        var timeline = QuickTimeVideoTimeline.inspect(source, DISPLAY).orElseThrow();

        assertTrue(timeline.fractionalCadence());
        assertEquals(92, timeline.frames().size());
        assertEquals(new Frame(460, 21, 20), timeline.frames().get(23));
        assertEquals(new Frame(481, 20, 21), timeline.frames().get(24));
        assertEquals(new Frame(1421, 20, 21), timeline.frames().get(71));
        assertEquals(new Frame(1441, 21, 20), timeline.frames().get(72));
        assertEquals(new Frame(1822, 20, 20), timeline.frames().getLast());
    }

    @Test
    void leavesOtherConstantRatesAndUnprovenDecodeCadencesOnTheHistoricalPath() throws Exception {
        int[] alternating = {20, 21, 20, 21, 20, 21, 20, 21};
        assertTrue(QuickTimeVideoTimeline.inspect(movie(alternating, ABSENT, ABSENT, ABSENT), DISPLAY).isEmpty());
        var drifts = movie(fractionalDurations(92, 23, 25), ABSENT, ABSENT, ABSENT);
        assertTrue(QuickTimeVideoTimeline.inspect(drifts, DISPLAY).isEmpty());
        var oddTies = movie(fractionalDurations(142, 23, 73, 122), ABSENT, ABSENT, ABSENT);
        assertTrue(QuickTimeVideoTimeline.inspect(oddTies, DISPLAY).isEmpty());
    }

    @Test
    void provesThePresentationSeparatelyFromTheDecodeCadence() throws Exception {
        int[] decode = fractionalDurations(92, 23, 72);
        int[] compositionOffsets = new int[decode.length];
        // Move the long presentation interval from image 23 to image 36, keeping both edits and DTS intact.
        Arrays.fill(compositionOffsets, 24, 37, -1);
        assertRefused(movie(decode, offsets(1, compositionOffsets), ABSENT, edit(1842, 0)),
                Reason.UNSUPPORTED_FRAME_TIMING);
    }

    @Test
    void requiresTheSamePhaseForIndividuallyPlausibleDecodeAndPresentationIntervals() throws Exception {
        int[] decode = fractionalDurations(92, 23, 72);
        int[] compositionOffsets = new int[decode.length];
        // The shifted boundaries admit a presentation phase of +0.01 tick, but DTS requires +0.04.
        compositionOffsets[24] = -1;
        compositionOffsets[73] = -1;
        compositionOffsets[74] = -1;
        assertRefused(movie(decode, offsets(1, compositionOffsets), ABSENT, edit(1842, 0)),
                Reason.UNSUPPORTED_FRAME_TIMING);
    }

    @Test
    void provesTheTerminalDurationAndRejectsAPartialFractionalEdit() throws Exception {
        int[] decode = fractionalDurations(74, 23, 72);
        var valid = movie(decode, ABSENT, ABSENT, edit(1482, 0));
        assertTrue(QuickTimeVideoTimeline.inspect(valid, DISPLAY).orElseThrow().fractionalCadence());
        int[] terminalSwap = new int[decode.length];
        terminalSwap[72] = 21;
        terminalSwap[73] = -21;
        assertRefused(movie(decode, offsets(1, terminalSwap), ABSENT, edit(1483, 0)),
                Reason.UNSUPPORTED_FRAME_TIMING);
        assertRefused(movie(decode, ABSENT, ABSENT, edit(1481, 0)),
                Reason.QUICKTIME_VIDEO_TIMELINE_EDIT);
    }

    @Test
    void appliesTheSampleBudgetOnlyWhenBuildingAVariableTimeline() throws Exception {
        int overBudget = 100_001;
        byte[] sizes = atom("stsz", ints(0, 128, overBudget));
        byte[] constant = atom("stts", ints(0, 1, overBudget, 20));
        assertTrue(QuickTimeVideoTimeline.inspect(movieWithTables(sizes, constant, CLOCK, overBudget * 20, ABSENT),
                DISPLAY).isEmpty());

        byte[] variable = atom("stts", ints(0, 2, overBudget - 1, 20, 1, 25));
        assertRefused(movieWithTables(sizes, variable, CLOCK, overBudget * 20 + 5, ABSENT),
                Reason.QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS);
    }

    @Test
    void requiresAnExactFullEditEvenWhenTheMovieUsesADifferentClock() throws Exception {
        var full = movie(DURATIONS, ABSENT, ABSENT, edit(170, 0), 1200, 85);
        assertTrue(QuickTimeVideoTimeline.inspect(full, DISPLAY).isPresent());
        assertRefused(movie(DURATIONS, ABSENT, ABSENT, edit(169, 0), 1200, 85), Reason.QUICKTIME_VIDEO_TIMELINE_EDIT);
        assertRefused(movie(DURATIONS, ABSENT, ABSENT, edit(85, 1)), Reason.QUICKTIME_VIDEO_TIMELINE_EDIT);
        assertRefused(movie(DURATIONS, ABSENT, ABSENT, edit(85, -1)), Reason.QUICKTIME_VIDEO_TIMELINE_EDIT);
    }

    @Test
    void rejectsDuplicateTimestampsAndGapsExceedingEveryDecodeDuration() throws Exception {
        assertRefused(movie(DURATIONS, offsets(1, 0, -20, 0), ABSENT, edit(85, 0)),
                Reason.QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS);
        assertRefused(movie(DURATIONS, offsets(1, 0, 0, 20), ABSENT, edit(105, 0)),
                Reason.QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS);
    }

    @Test
    void rejectsContradictoryOrUncorroboratedNegativeVersionZeroOffsets() throws Exception {
        int[] decode = {35, 30, 20};
        assertRefused(movie(decode, offsets(0, 0, 15, -45), composition(45, -45, 15, 0, 81), edit(80, 0)),
                Reason.QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS);
        assertRefused(movie(decode, offsets(0, 0, 15, -45), ABSENT, edit(80, 0)), Reason.QUICKTIME_VIDEO_TIMELINE_EDIT);
    }

    @Test
    void rejectsMissingDurationsAndCoverageBeyondTheDeclaredSampleCount() throws Exception {
        assertRefused(movie(new int[] {20, 0, 30}, ABSENT, ABSENT, ABSENT), Reason.QUICKTIME_VIDEO_TIMELINE_DURATION);
        assertRefused(movie(DURATIONS, ABSENT, ABSENT, ABSENT, CLOCK, 80), Reason.QUICKTIME_VIDEO_TIMELINE_DURATION);
        assertRefused(movie(DURATIONS, atom("ctts", ints(0, 1, 4, 20)), ABSENT, ABSENT),
                Reason.QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS);
    }

    @Test
    void refusesTruncatedAndInterruptedTableReads() throws Exception {
        Path truncated = movie(DURATIONS, ABSENT, ABSENT, ABSENT);
        byte[] content = Files.readAllBytes(truncated);
        Files.write(truncated, Arrays.copyOf(content, content.length - 1));
        assertRefused(truncated, Reason.QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS);

        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> QuickTimeVideoTimeline.inspect(truncated, DISPLAY));
        } finally {
            Thread.interrupted();
        }
    }

    private static void assertRefused(Path source, Reason reason) {
        var refusal = assertThrows(UnsupportedSourceException.class, () -> QuickTimeVideoTimeline.inspect(source, DISPLAY));
        assertEquals(reason, refusal.reason());
    }

    private static int[] fractionalDurations(int frameCount, int... longIntervals) {
        var durations = new int[frameCount];
        Arrays.fill(durations, 20);
        for (int index : longIntervals) {
            durations[index] = 21;
        }
        return durations;
    }

    private Path movie(int[] durations, byte[] ctts, byte[] cslg, byte[] edit) throws IOException {
        return movie(durations, ctts, cslg, edit, CLOCK, Arrays.stream(durations).sum());
    }

    private Path movie(int[] durations, byte[] ctts, byte[] cslg, byte[] edit, int movieClock, int mediaDuration)
            throws IOException {
        byte[] sizes = atom("stsz", ints(0, 128, durations.length));
        return movieWithTables(sizes, runs("stts", 0, durations), movieClock, mediaDuration, edit, ctts, cslg);
    }

    private Path movieWithTables(byte[] sizes, byte[] stts, int movieClock, int mediaDuration, byte[] edit,
                                 byte[]... extraTiming) throws IOException {
        return movieWithClocks(sizes, stts, movieClock, CLOCK, mediaDuration, edit, extraTiming);
    }

    private Path movieWithClocks(byte[] sizes, byte[] stts, int movieClock, int mediaClock, int mediaDuration,
                                 byte[] edit, byte[]... extraTiming) throws IOException {
        byte[] clock = atom("mdhd", ints(0, 0, 0, mediaClock, mediaDuration));
        byte[] handler = atom("hdlr", ints(0, 0, IsoMediaBoxes.type("vide")));
        byte[][] children = new byte[2 + extraTiming.length][];
        children[0] = sizes;
        children[1] = stts;
        System.arraycopy(extraTiming, 0, children, 2, extraTiming.length);
        byte[] table = atom("stbl", children);
        byte[] media = atom("mdia", clock, handler, atom("minf", table));
        byte[] header = atom("mvhd", ints(0, 0, 0, movieClock, 200));
        return Files.write(directory.resolve("movie.mov"), atom("moov", header, atom("trak", edit, media)));
    }

    private static byte[] edit(int duration, int start) {
        return atom("edts", atom("elst", ints(0, 1, duration, start, 65536)));
    }

    private static byte[] offsets(int version, int... values) {
        return runs("ctts", version, values);
    }

    private static byte[] composition(int shift, int min, int max, int start, int end) {
        return atom("cslg", ints(0, shift, min, max, start, end));
    }

    private static byte[] runs(String type, int version, int[] values) {
        var data = ByteBuffer.allocate(8 + 8 * values.length).putInt(version << 24).putInt(values.length);
        for (int value : values) {
            data.putInt(1).putInt(value);
        }
        return atom(type, data.array());
    }

    private static byte[] atom(String type, byte[]... payload) {
        int size = 8 + Arrays.stream(payload).mapToInt(bytes -> bytes.length).sum();
        var data = ByteBuffer.allocate(size).putInt(size).put(type.getBytes(StandardCharsets.US_ASCII));
        for (byte[] bytes : payload) {
            data.put(bytes);
        }
        return data.array();
    }

    private static byte[] ints(int... values) {
        var data = ByteBuffer.allocate(values.length * Integer.BYTES);
        for (int value : values) {
            data.putInt(value);
        }
        return data.array();
    }
}
