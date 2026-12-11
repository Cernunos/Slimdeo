// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.LongConsumer;

/** Reads complete FFmpeg progress records without accumulating the output of a long run. */
final class FfmpegFrameProgress {
    private static final int MAX_LINE_BYTES = 128;

    private FfmpegFrameProgress() {
    }

    static void read(InputStream input, LongConsumer frameCounts) throws IOException {
        try (var stream = new BufferedInputStream(input)) {
            var bytes = new byte[MAX_LINE_BYTES];
            int length = 0;
            long frame = -1;
            for (int value; (value = stream.read()) != -1; ) {
                if (value != '\n') {
                    if (length < bytes.length) {
                        bytes[length++] = (byte) value;
                    } else {
                        length = bytes.length + 1;
                    }
                    continue;
                }
                if (length <= bytes.length) {
                    String line = new String(bytes, 0, length, StandardCharsets.US_ASCII).strip();
                    if (line.startsWith("frame=")) {
                        frame = parseFrame(line.substring("frame=".length()).strip());
                    } else if (line.startsWith("progress=")) {
                        if (frame >= 0 && (line.equals("progress=continue") || line.equals("progress=end"))) {
                            frameCounts.accept(frame);
                        }
                        frame = -1;
                    }
                }
                length = 0;
            }
        }
    }

    private static long parseFrame(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException unavailable) {
            return -1;
        }
    }
}
