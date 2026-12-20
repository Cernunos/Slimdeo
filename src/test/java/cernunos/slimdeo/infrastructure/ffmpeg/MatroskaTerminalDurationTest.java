// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegFrameTiming.FrameSpan;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegFrameTiming.PresentationDuration;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatroskaTerminalDurationTest {
    private static final BigDecimal TOLERANCE = new BigDecimal("0.001");
    private static final FrameSpan SOURCE = new FrameSpan(new BigDecimal("21.799388888888888889"),
            new BigDecimal("0.016811111111111111"));
    private static final FrameSpan ROUNDED = new FrameSpan(new BigDecimal("21.799"), new BigDecimal("0.016"));

    @TempDir
    Path work;

    @Test
    void restoresTheFractionalTerminalEndWithoutChangingTolerance() throws Exception {
        var fixture = write("0100767E", false, 0x81, 0);
        assertFalse(ROUNDED.matches(SOURCE, TOLERANCE));
        var repaired = observedTerminal(fixture, fixture.packetPosition(), "21799", qualifiedPixel());
        assertEquals(new FrameSpan(ROUNDED.start(), new BigDecimal("0.016807550")), repaired);
        assertTrue(repaired.matches(SOURCE, TOLERANCE));
    }

    @Test
    void refusesAnExplicitSixteenMillisecondBlockGroup() throws Exception {
        var fixture = write("0100767E", true, 0x81, 0);
        var observed = observedTerminal(fixture, fixture.packetPosition(), "21799", qualifiedPixel());
        assertEquals(ROUNDED, observed);
        assertFalse(observed.matches(SOURCE, TOLERANCE));
    }

    @Test
    void stillRefusesAnEndOutsideTheExistingTolerance() throws Exception {
        var fixture = write("00F42464", false, 0x81, 0);
        var observed = observedTerminal(fixture, fixture.packetPosition(), "21799", qualifiedPixel());
        assertEquals(new BigDecimal("0.016000100"), observed.duration());
        assertFalse(observed.matches(SOURCE, TOLERANCE));
    }

    @Test
    void requiresTheDecodedPositionTimestampAndQualifiedSource() throws Exception {
        var fixture = write("0100767E", false, 0x81, 0);
        assertEquals(ROUNDED, observedTerminal(fixture, fixture.packetPosition() + 1, "21799", qualifiedPixel()));
        assertEquals(ROUNDED, observedTerminal(fixture, fixture.packetPosition(), "21800", qualifiedPixel()));
        var ordinarySource = new PresentationDuration(false, qualifiedPixel().nominal());
        assertEquals(ROUNDED, observedTerminal(fixture, fixture.packetPosition(), "21799", ordinarySource));
    }

    @Test
    void rejectsABlockFromAnotherTrack() throws Exception {
        var fixture = write("0100767E", false, 0x82, 0);
        assertEquals(ROUNDED, observedTerminal(fixture, fixture.packetPosition(), "21799", qualifiedPixel()));
    }

    @ParameterizedTest
    @ValueSource(ints = {0x02, 0x08, 0x40})
    void rejectsLacedInvisibleOrReservedBlockFlags(int flags) throws Exception {
        var fixture = write("0100767E", false, 0x81, flags);
        assertEquals(ROUNDED, observedTerminal(fixture, fixture.packetPosition(), "21799", qualifiedPixel()));
    }

    private static FrameSpan observedTerminal(Fixture fixture, long position, String timestamp,
                                               PresentationDuration presentation) throws InterruptedException {
        var row = new Row("frame", Map.of("pts", timestamp, "duration", "16", "pkt_pos", Long.toString(position)),
                Map.of(), Map.of(), List.of());
        return FfmpegFrameTiming.terminalSpan(fixture.path(), row, Optional.of(ROUNDED), SOURCE, TOLERANCE, presentation)
                .orElseThrow();
    }

    private static PresentationDuration qualifiedPixel() throws IOException {
        var nominal = FfmpegFrameTiming.MatroskaDefaultDuration.fromAverageFrameRate("10174/171", TOLERANCE);
        return new PresentationDuration(true, Optional.of(nominal));
    }

    private Fixture write(String defaultDuration, boolean explicit, int track, int flags) throws IOException {
        byte[] header = element("1A45DFA3", element("4282", hex("6D6174726F736B61")));
        byte[] info = element("1549A966", element("2AD7B1", hex("0F4240")));
        byte[] video = element("AE", element("D7", hex("01")), element("83", hex("01")),
                element("86", hex("565F415631")), element("23E383", hex(defaultDuration)));
        byte[] audio = element("AE", element("D7", hex("02")), element("83", hex("02")));
        byte[] tracks = element("1654AE6B", video, audio);
        var block = new byte[]{(byte) track, 0, 7, (byte) flags, (byte) 0xA9};
        byte[] duration = explicit ? element("9B", hex("10")) : new byte[0];
        byte[] content = explicit ? element("A0", element("A1", block), duration) : element("A3", block);
        byte[] cluster = element("1F43B675", element("E7", hex("5520")), content);
        byte[] candidate = concat(header, element("18538067", info, tracks, cluster));
        var path = Files.write(work.resolve("candidate.mkv"), candidate);
        return new Fixture(path, candidate.length - block.length - duration.length);
    }

    private static byte[] element(String id, byte[]... children) {
        byte[] payload = concat(children);
        if (payload.length >= 127) {
            throw new IllegalArgumentException("The fixture uses only one-byte element sizes");
        }
        return concat(hex(id), new byte[]{(byte) (0x80 | payload.length)}, payload);
    }

    private static byte[] concat(byte[]... parts) {
        var bytes = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            bytes.writeBytes(part);
        }
        return bytes.toByteArray();
    }

    private static byte[] hex(String value) {
        return HexFormat.of().parseHex(value);
    }

    private record Fixture(Path path, long packetPosition) { }
}
