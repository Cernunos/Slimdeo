// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HevcSpsColorTest {
    // SPS from the repository's synthetic, full-range BT.709 single-mett fixture.
    private static final String SYNTHETIC_SPS = "42010101600000030090000003000003001ea0308125964a924caf016e020202"
            + "08000003000800000300f040";

    @Test
    void distinguishesLimitedSrgbAndFullRangeBt709() {
        assertEquals(Optional.of(new Mp4ColorSignal(1, 1, 1, true)), HevcSpsColor.read(configuration(sequence())));

        assertEquals(Optional.of(new Mp4ColorSignal(1, 13, 1, false)), HevcSpsColor.read(configuration(
                HexFormat.of().parseHex(SYNTHETIC_SPS.replace("6e020202", "6a021a02")))));
    }

    @Test
    void rejectsDuplicateTruncatedAndUndeclaredColor() {
        byte[] sps = sequence();
        byte[] complete = configuration(sps);

        assertEquals(Optional.empty(), HevcSpsColor.read(configuration(sps, sps)));
        assertEquals(Optional.empty(), HevcSpsColor.read(Arrays.copyOf(complete, complete.length - 1)));
        assertEquals(Optional.empty(), HevcSpsColor.read(configuration(Arrays.copyOf(sps, 24))));
        assertEquals(Optional.empty(), HevcSpsColor.read(configuration(
                HexFormat.of().parseHex(SYNTHETIC_SPS.replace("6e020202", "6c020202")))));
    }

    @Test
    void doesNotInferColorFromTheUnsupportedSubLayerSyntax() {
        byte[] sps = sequence();
        sps[2] |= 2;

        assertEquals(Optional.empty(), HevcSpsColor.read(configuration(sps)));
    }

    private static byte[] sequence() {
        return HexFormat.of().parseHex(SYNTHETIC_SPS);
    }

    private static byte[] configuration(byte[]... sequences) {
        int size = 26 + Arrays.stream(sequences).mapToInt(sequence -> 2 + sequence.length).sum();
        var buffer = ByteBuffer.allocate(size);
        buffer.put(0, (byte) 1);
        buffer.position(22).put((byte) 1).put((byte) 0xa1).putShort((short) sequences.length);
        for (byte[] sequence : sequences) {
            buffer.putShort((short) sequence.length).put(sequence);
        }
        return buffer.array();
    }
}
