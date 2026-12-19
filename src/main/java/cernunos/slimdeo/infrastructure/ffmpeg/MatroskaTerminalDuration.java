// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Recovers the exact default duration for an observed, unlaced terminal AV1 SimpleBlock. */
final class MatroskaTerminalDuration {
    private static final int EBML = 0x1A45DFA3;
    private static final int DOC_TYPE = 0x4282;
    private static final int SEGMENT = 0x18538067;
    private static final int INFO = 0x1549A966;
    private static final int TIMESTAMP_SCALE = 0x2AD7B1;
    private static final int TRACKS = 0x1654AE6B;
    private static final int TRACK_ENTRY = 0xAE;
    private static final int TRACK_NUMBER = 0xD7;
    private static final int TRACK_TYPE = 0x83;
    private static final int VIDEO_TRACK_TYPE = 1;
    private static final int CODEC_ID = 0x86;
    private static final int DEFAULT_DURATION = 0x23E383;
    private static final int FLAG_ENABLED = 0xB9;
    private static final int TRACK_TIMESTAMP_SCALE = 0x23314F;
    private static final int TRACK_OFFSET = 0x537F;
    private static final int CODEC_DELAY = 0x56AA;
    private static final int SEEK_PRE_ROLL = 0x56BB;
    private static final int CONTENT_ENCODINGS = 0x6D80;
    private static final int CLUSTER = 0x1F43B675;
    private static final int TIMESTAMP = 0xE7;
    private static final int SIMPLE_BLOCK = 0xA3;
    // Keyframe and discardable only; invisible, laced or reserved flags do not prove one displayed frame.
    private static final int VISIBLE_UNLACED_FLAGS = 0x81;
    private static final long NANOS_PER_MILLISECOND = 1_000_000L;
    private static final int MAX_HEADER_CHILDREN = 128;
    private static final int MAX_CLUSTER_CHILDREN = 8_192;
    private static final int MAX_SEGMENT_CHILDREN = 131_072;

    private MatroskaTerminalDuration() { }

    static Optional<BigDecimal> read(Path candidate, Row decoded) throws InterruptedException {
        try (var file = new RandomAccessFile(candidate.toFile(), "r")) {
            long duration = readDefaultDuration(file, decoded.number("pkt_pos"), decoded.number("pts"));
            // FFprobe exposes the integer floor in stream ticks. Do not mask an explicit or altered duration.
            if (duration % NANOS_PER_MILLISECOND == 0 || duration / NANOS_PER_MILLISECOND != decoded.duration()) {
                return Optional.empty();
            }
            return Optional.of(BigDecimal.valueOf(duration, 9));
        } catch (IOException unproven) {
            return Optional.empty();
        }
    }

    private static long readDefaultDuration(RandomAccessFile file, long packetPosition, long decodedPts)
            throws IOException, InterruptedException {
        var header = element(file, 0, file.length());
        var segment = element(file, header.end(), file.length());
        if (header.type() != EBML || segment.type() != SEGMENT || segment.end() != file.length()
                || !textEquals(file, required(children(file, header, MAX_HEADER_CHILDREN), DOC_TYPE), "matroska")) {
            throw unproven();
        }
        var contents = children(file, segment, MAX_SEGMENT_CHILDREN);
        var metadata = required(contents, INFO);
        var info = children(file, metadata, MAX_HEADER_CHILDREN);
        var tracks = required(contents, TRACKS);
        var cluster = containingCluster(contents, packetPosition);
        if (optionalUInt(file, info, TIMESTAMP_SCALE, NANOS_PER_MILLISECOND) != NANOS_PER_MILLISECOND
                || metadata.end() > cluster.payload() || tracks.end() > cluster.payload()) {
            throw unproven();
        }
        var video = videoTrack(file, tracks);
        requireBlock(file, cluster, packetPosition, decodedPts, video.number());
        return video.defaultDuration();
    }

    private static Track videoTrack(RandomAccessFile file, Element tracks) throws IOException, InterruptedException {
        var numbers = new HashSet<Long>();
        Track video = null;
        for (var entry : children(file, tracks, MAX_HEADER_CHILDREN)) {
            if (entry.type() != TRACK_ENTRY) {
                continue;
            }
            var fields = children(file, entry, MAX_HEADER_CHILDREN);
            long number = uint(file, required(fields, TRACK_NUMBER));
            if (number == 0 || !numbers.add(number)) {
                throw unproven();
            }
            if (uint(file, required(fields, TRACK_TYPE)) == VIDEO_TRACK_TYPE) {
                if (video != null) {
                    throw unproven();
                }
                video = qualifiedVideo(file, fields, number);
            }
        }
        if (video == null) {
            throw unproven();
        }
        return video;
    }

    private static Track qualifiedVideo(RandomAccessFile file, List<Element> fields, long number) throws IOException {
        if (!textEquals(file, required(fields, CODEC_ID), "V_AV1")
                || optionalUInt(file, fields, FLAG_ENABLED, 1) != 1
                || optionalUInt(file, fields, CODEC_DELAY, 0) != 0
                || optionalUInt(file, fields, SEEK_PRE_ROLL, 0) != 0
                || fields.stream().anyMatch(field -> unsupportedTrackTiming(field.type()))) {
            throw unproven();
        }
        return new Track(number, uint(file, required(fields, DEFAULT_DURATION)));
    }

    private static boolean unsupportedTrackTiming(int type) {
        return type == TRACK_TIMESTAMP_SCALE || type == TRACK_OFFSET || type == CONTENT_ENCODINGS;
    }

    private static Element containingCluster(List<Element> elements, long position) throws IOException {
        for (var element : elements) {
            if (element.type() == CLUSTER && position >= element.payload() && position < element.end()) {
                return element;
            }
        }
        throw unproven();
    }

    private static void requireBlock(RandomAccessFile file, Element cluster, long position, long pts, long track)
            throws IOException, InterruptedException {
        var children = children(file, cluster, MAX_CLUSTER_CHILDREN);
        long timestamp = uint(file, required(children, TIMESTAMP));
        var block = children.stream().filter(child -> child.type() == SIMPLE_BLOCK && child.payload() == position)
                .findFirst().orElseThrow(MatroskaTerminalDuration::unproven);
        file.seek(block.payload());
        long number = vint(file, block.end(), false);
        if (block.end() - file.getFilePointer() <= Short.BYTES + Byte.BYTES) {
            throw unproven();
        }
        long offset = file.readShort();
        int flags = file.readUnsignedByte();
        if (number != track || (flags & ~VISIBLE_UNLACED_FLAGS) != 0 || pts < 0 || timestamp != pts - offset) {
            throw unproven();
        }
    }

    private static List<Element> children(RandomAccessFile file, Element parent, int limit)
            throws IOException, InterruptedException {
        var entries = new ArrayList<Element>();
        for (long offset = parent.payload(); offset < parent.end(); ) {
            if (Thread.interrupted()) {
                throw new InterruptedException("Matroska timing verification cancelled");
            }
            if (entries.size() == limit) {
                throw unproven();
            }
            var child = element(file, offset, parent.end());
            entries.add(child);
            offset = child.end();
        }
        return entries;
    }

    private static Element optional(List<Element> entries, int type) throws IOException {
        var matches = entries.stream().filter(entry -> entry.type() == type).toList();
        if (matches.size() > 1) {
            throw unproven();
        }
        return matches.isEmpty() ? null : matches.getFirst();
    }

    private static Element required(List<Element> entries, int type) throws IOException {
        var match = optional(entries, type);
        if (match == null) {
            throw unproven();
        }
        return match;
    }

    private static long optionalUInt(RandomAccessFile file, List<Element> entries, int type, long fallback) throws IOException {
        var match = optional(entries, type);
        return match == null ? fallback : uint(file, match);
    }

    private static long uint(RandomAccessFile file, Element element) throws IOException {
        if (element.length() == 0 || element.length() > Long.BYTES) {
            throw unproven();
        }
        file.seek(element.payload());
        long value = 0;
        for (int i = 0; i < element.length(); i++) {
            value = (value << Byte.SIZE) | file.readUnsignedByte();
        }
        if (value < 0) {
            throw unproven();
        }
        return value;
    }

    private static boolean textEquals(RandomAccessFile file, Element element, String expected) throws IOException {
        byte[] text = expected.getBytes(StandardCharsets.US_ASCII);
        if (element.length() != text.length) {
            return false;
        }
        file.seek(element.payload());
        byte[] actual = new byte[text.length];
        file.readFully(actual);
        return Arrays.equals(actual, text);
    }

    private static Element element(RandomAccessFile file, long offset, long end) throws IOException {
        file.seek(offset);
        int type = Math.toIntExact(vint(file, end, true));
        long size = vint(file, end, false);
        long payload = file.getFilePointer();
        if (size > end - payload) {
            throw unproven();
        }
        return new Element(type, payload, payload + size);
    }

    private static long vint(RandomAccessFile file, long end, boolean id) throws IOException {
        if (file.getFilePointer() >= end) {
            throw unproven();
        }
        int head = file.readUnsignedByte();
        int remaining = Integer.numberOfLeadingZeros(head) - (Integer.SIZE - Byte.SIZE);
        if (remaining > 7 || (id && remaining > 3) || remaining > end - file.getFilePointer()) {
            throw unproven();
        }
        int marker = 0x80 >>> remaining;
        long value = id ? head : head ^ marker;
        for (int i = 0; i < remaining; i++) {
            value = (value << Byte.SIZE) | file.readUnsignedByte();
        }
        if (!id && value == (1L << (7 * (remaining + 1))) - 1) {
            throw unproven();
        }
        return value;
    }

    private static IOException unproven() {
        return new IOException("Matroska does not prove a default duration for the decoded terminal frame");
    }

    private record Element(int type, long payload, long end) {
        long length() {
            return end - payload;
        }
    }

    private record Track(long number, long defaultDuration) { }
}
