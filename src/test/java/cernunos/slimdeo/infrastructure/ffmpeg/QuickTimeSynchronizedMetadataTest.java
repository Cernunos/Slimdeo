// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.Arrays;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.infrastructure.ffmpeg.QuickTimeTimedMetadata.Edit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class QuickTimeSynchronizedMetadataTest {
    private static final long MEDIA_CLOCK = 90_000;
    private static final long MOVIE_CLOCK = 10_000;
    private static final long[] VIDEO_INTERVALS = {1500, 1500, 1250, 1498};
    private static final long[] SUFFIX_INTERVALS = {1500, 1250, 1498};
    private static final Edit LEADING_EDIT = new Edit(167, 472, 0);

    @Test
    void provesTheVideoSuffixAndRetainsBothOriginalPacketClocks() throws UnsupportedSourceException {
        var metadata = metadata(SUFFIX_INTERVALS, LEADING_EDIT);
        metadata.requireVideoTiming(video(MOVIE_CLOCK, VIDEO_INTERVALS));
        metadata.requireClock("1/90000");

        metadata.requirePacket(0, 0, 0, 0, 1500, false);
        metadata.requirePacket(1, 0, 1500, 1500, 1250, false);
        metadata.requirePacket(2, 1500, 2750, 2750, 1498, false);
        metadata.requirePacket(0, 0, 1503, 1503, 1500, true);
        metadata.requirePacket(1, 1503, 3003, 3003, 1250, true);
        metadata.requirePacket(2, 3003, 4253, 4253, 1498, true);
    }

    @Test
    void refusesDifferentMovieClocksAndEditsThatMoveOrTrimMedia() {
        assertTimelineRefusal(metadata(SUFFIX_INTERVALS, LEADING_EDIT), video(1_000, VIDEO_INTERVALS));
        assertTimelineRefusal(metadata(SUFFIX_INTERVALS, new Edit(166, 472, 0)), video(MOVIE_CLOCK, VIDEO_INTERVALS));
        assertTimelineRefusal(metadata(SUFFIX_INTERVALS, new Edit(167, 471, 0)), video(MOVIE_CLOCK, VIDEO_INTERVALS));
        assertTimelineRefusal(metadata(SUFFIX_INTERVALS, new Edit(167, 472, 1)), video(MOVIE_CLOCK, VIDEO_INTERVALS));
    }

    @Test
    void refusesMissingTerminalOrDisplacedInteriorSamples() {
        var video = video(MOVIE_CLOCK, VIDEO_INTERVALS);
        assertTimelineRefusal(metadata(SUFFIX_INTERVALS, null), video);
        assertTimelineRefusal(metadata(new long[] {1500, 1500, 1250}, null), video);
        assertTimelineRefusal(metadata(new long[] {1500, 1251, 1497}, LEADING_EDIT), video);
        assertTimelineRefusal(metadata(new long[] {1500, 1250}, LEADING_EDIT), video);
    }

    @Test
    void refusesSnapToVideoAndChecksTheFinalPacketLength() {
        var metadata = metadata(SUFFIX_INTERVALS, LEADING_EDIT);
        assertThrows(UnsupportedSourceException.class, () -> metadata.requirePacket(0, 0, 1500, 1500, 1500, true));
        assertThrows(UnsupportedSourceException.class, () -> metadata.requirePacket(0, 0, 1503, 1503, 1500, false));
        assertThrows(UnsupportedSourceException.class, () -> metadata.requirePacket(2, 3003, 4253, 4253, 1497, true));
    }

    private static QuickTimeSynchronizedMetadata metadata(long[] durations, Edit edit) {
        return new QuickTimeSynchronizedMetadata(MEDIA_CLOCK, Arrays.stream(durations).sum(),
                durations, Optional.ofNullable(edit));
    }

    private static QuickTimeVideoTables video(long movieClock, long[] durations) {
        return new QuickTimeVideoTables(MEDIA_CLOCK, Arrays.stream(durations).sum(), movieClock,
                Optional.empty(), durations, new long[durations.length], Optional.empty(), Optional.empty());
    }

    private static void assertTimelineRefusal(QuickTimeSynchronizedMetadata metadata, QuickTimeVideoTables video) {
        var failure = assertThrows(UnsupportedSourceException.class, () -> metadata.requireVideoTiming(video));
        assertEquals(Reason.METT_SAMPLE_TIMELINE, failure.reason());
    }
}
