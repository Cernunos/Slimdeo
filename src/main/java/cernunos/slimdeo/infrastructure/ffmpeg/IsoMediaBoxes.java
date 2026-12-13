// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.DataInput;
import java.io.IOException;
import java.io.RandomAccessFile;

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
