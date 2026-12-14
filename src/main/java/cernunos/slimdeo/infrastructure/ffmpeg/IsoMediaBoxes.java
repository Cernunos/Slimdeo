// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.DataInput;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.List;

/** Reads the common QuickTime and ISO BMFF box header within a caller-supplied boundary. */
final class IsoMediaBoxes {
    private IsoMediaBoxes() {
    }

    static int type(String fourcc) {
        return (fourcc.charAt(0) << 24) | (fourcc.charAt(1) << 16)
                | (fourcc.charAt(2) << 8) | fourcc.charAt(3);
    }

    static Box header(RandomAccessFile file, long offset, long end) throws IOException {
        file.seek(offset);
        return readHeader(file, offset, end);
    }

    static Box required(List<Box> boxes, int type) throws InvalidBox {
        var matches = boxes.stream().filter(box -> box.type() == type).toList();
        if (matches.size() != 1) {
            throw invalid("A required QuickTime metadata box is missing or duplicated.");
        }
        return matches.getFirst();
    }

    static long readUint(RandomAccessFile file, Box box, long offset) throws IOException {
        if (offset < 0 || offset > box.payloadLength() - Integer.BYTES) {
            throw invalid("A QuickTime metadata field is truncated.");
        }
        file.seek(box.payload() + offset);
        return Integer.toUnsignedLong(file.readInt());
    }

    static void requireVersionZero(RandomAccessFile file, Box box) throws IOException {
        if (readUint(file, box, 0) != 0) {
            throw invalid("A QuickTime timed metadata table has an unsupported version or flags.");
        }
    }

    static InvalidBox invalid(String message) {
        return new InvalidBox(message);
    }

    /** Reads a box from an input already positioned at its stated offset. */
    static Box readHeader(DataInput input, long offset, long end) throws IOException {
        if (end - offset < 8) {
            throw new InvalidBox("An MP4 metadata box header is truncated.");
        }
        long length = Integer.toUnsignedLong(input.readInt());
        int type = input.readInt();
        int header = 8;
        if (length == 1) {
            if (end - offset < 16) {
                throw new InvalidBox("An extended MP4 metadata box header is truncated.");
            }
            length = input.readLong();
            header = 16;
        } else if (length == 0) {
            length = end - offset;
        }
        if (length < header || length > end - offset) {
            throw new InvalidBox("An MP4 metadata box exceeds its enclosing file or box.");
        }
        return new Box(type, offset, length, header);
    }

    record Box(int type, long offset, long length, int header) {
        long payload() {
            return offset + header;
        }

        long payloadLength() {
            return length - header;
        }

        long end() {
            return offset + length;
        }
    }

    static final class InvalidBox extends IOException {
        InvalidBox(String message) {
            super(message);
        }
    }
}
