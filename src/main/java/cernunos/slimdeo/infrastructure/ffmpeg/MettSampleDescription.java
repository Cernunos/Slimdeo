// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.Box;

/** Recognizes the Pixel metadata MIME types and their qualified sample-entry layouts. */
record MettSampleDescription(String mimeType, Layout layout) {
    enum Layout { ISO, ANDROID_DUAL_MIME }

    private static final String META = "application/meta";
    private static final String MICROVIDEO_IMAGE = "application/microvideo-image-meta";
    private static final String MOTIONPHOTO_HIGHRES = "application/motionphoto-highres";
    private static final String MICROVIDEO_STREAM = "application/microvideo-meta-stream";
    private static final Set<String> VIDEO_MIME_TYPES = Set.of(META, MICROVIDEO_IMAGE);
    private static final Set<String> MOTION_PHOTO_MIME_TYPES = Set.of(MOTIONPHOTO_HIGHRES, MICROVIDEO_STREAM, MICROVIDEO_IMAGE);
    private static final List<String> PIXEL_MIME_TYPES = List.of(META, MICROVIDEO_IMAGE, MOTIONPHOTO_HIGHRES, MICROVIDEO_STREAM);
    private static final int MAX_DESCRIPTION_BYTES = PIXEL_MIME_TYPES.stream().mapToInt(String::length)
            .map(length -> 2 * (length + 1)).max().orElseThrow();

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

    static void requireQualifiedLayout(List<MettSampleDescription> descriptions, TimedMetadataProfile profile)
            throws IOException {
        var expectedMimeTypes = switch (profile) {
            case PIXEL_MOTION_PHOTO -> MOTION_PHOTO_MIME_TYPES;
            case PIXEL_SLOW_MOTION -> Set.of(META);
            case PIXEL_METT -> VIDEO_MIME_TYPES;
            case QUICKTIME_MEBX -> throw invalid("A boxed metadata profile cannot use text sample descriptions.");
        };
        var mimeTypes = descriptions.stream().map(MettSampleDescription::mimeType).collect(Collectors.toSet());
        if (descriptions.size() != expectedMimeTypes.size() || !mimeTypes.equals(expectedMimeTypes)) {
            throw invalid("The MP4 timed metadata does not have the qualified set of MIME types.");
        }
        var expectedLayout = profile == TimedMetadataProfile.PIXEL_METT
                ? descriptions.getFirst().layout() : Layout.ANDROID_DUAL_MIME;
        if (descriptions.stream().anyMatch(description -> description.layout() != expectedLayout)) {
            throw invalid("The MP4 timed metadata does not use a qualified sample-entry layout for every track.");
        }
    }

    boolean isPunctual() {
        return MICROVIDEO_IMAGE.equals(mimeType);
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
