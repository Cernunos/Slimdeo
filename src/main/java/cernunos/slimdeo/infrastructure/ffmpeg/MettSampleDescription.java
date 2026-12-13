// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.Box;

/** Recognizes the two Pixel metadata MIME types and their qualified sample-entry layouts. */
record MettSampleDescription(String mimeType, Layout layout) {
    enum Layout { ISO, ANDROID_DUAL_MIME }

    private static final String MICROVIDEO_IMAGE = "application/microvideo-image-meta";
    private static final List<String> PIXEL_MIME_TYPES = List.of("application/meta", MICROVIDEO_IMAGE);
    private static final int MAX_DESCRIPTION_BYTES = 2 * (MICROVIDEO_IMAGE.length() + 1);

    static MettSampleDescription read(RandomAccessFile file, Box entry) throws IOException {
        if (entry.payloadLength() > MAX_DESCRIPTION_BYTES) {
            throw invalid("The MP4 timed metadata sample description exceeds the qualified size.");
        }
        byte[] body = new byte[Math.toIntExact(entry.payloadLength())];
        file.seek(entry.payload());
        file.readFully(body);
        for (String mime : PIXEL_MIME_TYPES) {
            byte[] terminatedMime = (mime + '\0').getBytes(StandardCharsets.US_ASCII);
            if (Arrays.equals(body, isoDescription(terminatedMime))) {
                return new MettSampleDescription(mime, Layout.ISO);
            }
            if (Arrays.equals(body, androidDescription(terminatedMime))) {
                return new MettSampleDescription(mime, Layout.ANDROID_DUAL_MIME);
            }
        }
        throw invalid("The MP4 timed metadata requires a qualified MIME and unencoded sample description.");
    }

    static void requireQualifiedPair(List<MettSampleDescription> descriptions) throws IOException {
        if (descriptions.size() != 2 || descriptions.getFirst().mimeType().equals(descriptions.getLast().mimeType())
                || descriptions.getFirst().layout() != descriptions.getLast().layout()) {
            throw invalid("The MP4 timed metadata requires two distinct qualified MIME types in the same layout.");
        }
    }

    private static byte[] isoDescription(byte[] mime) {
        // Six reserved zero bytes, local data-reference index 1, empty content_encoding and terminated MIME.
        return ByteBuffer.allocate(9 + mime.length).position(6).putShort((short) 1).put((byte) 0).put(mime).array();
    }

    private static byte[] androidDescription(byte[] mime) {
        // Android API 29 retains compatibility by writing the same MIME string twice in place of the ISO fields.
        return ByteBuffer.allocate(2 * mime.length).put(mime).put(mime).array();
    }

    private static IsoMediaBoxes.InvalidBox invalid(String message) {
        return new IsoMediaBoxes.InvalidBox(message);
    }
}
