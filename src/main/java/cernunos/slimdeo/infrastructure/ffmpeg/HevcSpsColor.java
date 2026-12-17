// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Optional;

/** Reads the explicitly declared VUI color of one SPS in an HEVC decoder configuration record. */
final class HevcSpsColor {
    private static final int CONFIGURATION_HEADER_BYTES = 23;
    private static final int SEQUENCE_PARAMETER_SET = 33;
    private static final int MAX_SHORT_TERM_REFERENCES = 64;

    private HevcSpsColor() { }

    static Optional<Mp4ColorSignal> read(byte[] configuration) {
        try {
            return singleSequence(ByteBuffer.wrap(configuration)).map(HevcSpsColor::rbsp).map(Bits::new)
                    .flatMap(HevcSpsColor::readVui);
        } catch (BufferUnderflowException | UnverifiedSyntax invalid) {
            return Optional.empty();
        }
    }

    private static Optional<byte[]> singleSequence(ByteBuffer configuration) {
        if (configuration.remaining() < CONFIGURATION_HEADER_BYTES || configuration.get() != 1) {
            return Optional.empty();
        }
        configuration.position(CONFIGURATION_HEADER_BYTES - 1);
        int arrays = Byte.toUnsignedInt(configuration.get());
        byte[] sequence = null;
        for (int index = 0; index < arrays; index++) {
            int header = Byte.toUnsignedInt(configuration.get());
            int type = header & 63;
            int count = Short.toUnsignedInt(configuration.getShort());
            if ((header & 64) != 0 || count == 0) {
                return Optional.empty();
            }
            if (type == SEQUENCE_PARAMETER_SET) {
                if (sequence != null || count != 1) {
                    return Optional.empty();
                }
                sequence = new byte[Short.toUnsignedInt(configuration.getShort())];
                configuration.get(sequence);
            } else {
                skipUnits(configuration, count, type);
            }
        }
        return configuration.hasRemaining() ? Optional.empty() : Optional.ofNullable(sequence);
    }

    private static void skipUnits(ByteBuffer configuration, int count, int type) {
        for (int index = 0; index < count; index++) {
            int length = Short.toUnsignedInt(configuration.getShort());
            if (length < 2 || length > configuration.remaining()) {
                throw new UnverifiedSyntax();
            }
            int start = configuration.position();
            if ((configuration.get(start) & 0xfe) != type << 1) {
                throw new UnverifiedSyntax();
            }
            configuration.position(start + length);
        }
    }

    private static byte[] rbsp(byte[] nal) {
        if (nal.length < 3 || Byte.toUnsignedInt(nal[0]) != SEQUENCE_PARAMETER_SET << 1 || nal[1] != 1) {
            throw new UnverifiedSyntax();
        }
        byte[] result = new byte[nal.length - 2];
        int size = 0;
        int zeros = 0;
        for (int index = 2; index < nal.length; index++) {
            int value = Byte.toUnsignedInt(nal[index]);
            if (zeros == 2 && value <= 3) {
                if (value != 3 || index + 1 == nal.length || Byte.toUnsignedInt(nal[index + 1]) > 3) {
                    throw new UnverifiedSyntax();
                }
                zeros = 0;
                continue;
            }
            result[size++] = nal[index];
            zeros = value == 0 ? zeros + 1 : 0;
        }
        return Arrays.copyOf(result, size);
    }

    private static Optional<Mp4ColorSignal> readVui(Bits bits) {
        skipSpsPrefix(bits);
        if (!bits.flag()) {
            return Optional.empty();
        }
        if (bits.flag() && bits.read(8) == 255) {
            bits.skip(32);
        }
        if (bits.flag()) {
            bits.skip(1);
        }
        if (!bits.flag()) {
            return Optional.empty();
        }
        bits.skip(3);
        boolean fullRange = bits.flag();
        if (!bits.flag()) {
            return Optional.empty();
        }
        return Optional.of(new Mp4ColorSignal(bits.read(8), bits.read(8), bits.read(8), fullRange));
    }

    private static void skipSpsPrefix(Bits bits) {
        bits.skip(4); // sps_video_parameter_set_id
        if (bits.read(3) != 0) {
            throw new UnverifiedSyntax();
        }
        bits.skip(1 + 96); // nesting flag and general profile_tier_level
        bits.unsigned();
        if (bits.unsigned() != 1) {
            throw new UnverifiedSyntax();
        }
        bits.skipUnsigned(2); // sample width and height
        if (bits.flag()) {
            bits.skipUnsigned(4);
        }
        bits.skipUnsigned(3); // component depths and log2_max_pic_order_cnt_lsb_minus4
        bits.skip(1); // sub-layer ordering flag, with exactly one sub-layer
        bits.skipUnsigned(9); // buffering, coding and transform hierarchy
        if (bits.flag() && bits.flag()) {
            throw new UnverifiedSyntax();
        }
        bits.skip(2); // AMP and SAO
        if (bits.flag()) {
            throw new UnverifiedSyntax();
        }
        skipShortTermReferences(bits);
        if (bits.flag()) {
            throw new UnverifiedSyntax();
        }
        bits.skip(2); // temporal MVP and strong intra smoothing
    }

    private static void skipShortTermReferences(Bits bits) {
        int sets = bits.unsigned();
        if (sets > MAX_SHORT_TERM_REFERENCES) {
            throw new UnverifiedSyntax();
        }
        for (int index = 0; index < sets; index++) {
            if (index != 0 && bits.flag()) {
                throw new UnverifiedSyntax();
            }
            int negative = bits.unsigned();
            int positive = bits.unsigned();
            if ((long) negative + positive > MAX_SHORT_TERM_REFERENCES) {
                throw new UnverifiedSyntax();
            }
            for (int picture = 0; picture < negative + positive; picture++) {
                bits.unsigned();
                bits.skip(1);
            }
        }
    }

    private static final class UnverifiedSyntax extends RuntimeException { }

    private static final class Bits {
        private final byte[] bytes;
        private int position;

        private Bits(byte[] bytes) {
            this.bytes = bytes;
        }

        private void skip(int count) {
            if (count > bytes.length * Byte.SIZE - position) {
                throw new UnverifiedSyntax();
            }
            position += count;
        }

        private int read(int count) {
            int start = position;
            skip(count);
            int value = 0;
            for (int bit = start; bit < position; bit++) {
                value = (value << 1) | ((bytes[bit / Byte.SIZE] >>> (7 - bit % Byte.SIZE)) & 1);
            }
            return value;
        }

        private boolean flag() {
            return read(1) != 0;
        }

        private int unsigned() {
            int leadingZeros = 0;
            while (!flag()) {
                if (++leadingZeros > 30) {
                    throw new UnverifiedSyntax();
                }
            }
            return (1 << leadingZeros) - 1 + read(leadingZeros);
        }

        private void skipUnsigned(int count) {
            for (int index = 0; index < count; index++) {
                unsigned();
            }
        }
    }
}
