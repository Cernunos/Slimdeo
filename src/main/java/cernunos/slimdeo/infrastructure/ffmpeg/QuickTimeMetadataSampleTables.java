// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.Box;

import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.invalid;
import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.readUint;
import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.requireVersionZero;
import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.required;
import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.type;

/** Validates the timed sample tables and reads a qualified terminal sample that demuxers may omit. */
final class QuickTimeMetadataSampleTables {
    private static final long MAX_PAYLOAD_BYTES = 16L * 1024 * 1024;
    private static final long MAX_SAMPLE_BYTES = 1024 * 1024;
    private static final long MAX_SAMPLES = 100_000;

    private QuickTimeMetadataSampleTables() { }

    static Samples read(RandomAccessFile file, List<Box> table, SampleBudget budget, Optional<Clock> mediaClock,
                        Optional<MettSampleDescription> mett, TimedMetadataProfile profile, List<Box> mediaData,
                        Optional<QuickTimeTimedMetadata.Edit> edit) throws IOException, InterruptedException {
        boolean synchronizedSamples = profile == TimedMetadataProfile.PIXEL_SLOW_MOTION;
        try {
            var sizes = readSampleSizes(file, required(table, type("stsz")), budget);
            var timing = readSampleTimes(file, required(table, type("stts")), sizes.count(), synchronizedSamples);
            if (mett.isEmpty()) {
                if (timing.terminalZero()) {
                    throw invalid("Boxed timed metadata requires positive sample durations.");
                }
                return new Samples(sizes.count(), Optional.empty());
            }
            var chunks = readChunkOffsets(file, table, sizes.count());
            if (synchronizedSamples) {
                var clock = mediaClock.orElseThrow();
                var synchronizedTiming = requireSynchronizedSamples(file, table, sizes, timing, clock, edit, chunks);
                return new Samples(sizes.count(), Optional.empty(), Optional.of(synchronizedTiming));
            }
            if (!timing.terminalZero()) {
                return new Samples(sizes.count(), Optional.empty());
            }
            var clock = mediaClock.orElseThrow();
            requireTerminalLayout(mett.orElseThrow(), sizes, timing, clock.duration(file), profile, table, edit.isPresent());
            int lastChunkSize = lastChunkSize(file, required(table, type("stsc")), chunks.count(), sizes.count());
            var terminal = readTerminal(file, sizes, chunks, lastChunkSize, timing, clock, mediaData);
            return new Samples(sizes.count(), Optional.of(terminal));
        } catch (IsoMediaBoxes.InvalidBox failure) {
            if (synchronizedSamples) {
                throw QuickTimeSynchronizedMetadata.unsupported(failure);
            }
            throw failure;
        }
    }

    private static QuickTimeSynchronizedMetadata requireSynchronizedSamples(RandomAccessFile file, List<Box> table,
                                                                             SampleSizes sizes, Timing timing,
                                                                             Clock clock, Optional<QuickTimeTimedMetadata.Edit> edit,
                                                                             ChunkOffsets chunks)
            throws IOException, InterruptedException {
        if (timing.terminalZero() || hasCompositionOffsets(table) || timing.duration() != clock.duration(file)) {
            throw QuickTimeSynchronizedMetadata.unsupported("The MP4 timed metadata has invalid duration or presentation edits.");
        }
        lastChunkSize(file, required(table, type("stsc")), chunks.count(), sizes.count());
        return new QuickTimeSynchronizedMetadata(clock.timescale(), timing.duration(), timing.intervals(), edit);
    }

    static Clock readClock(RandomAccessFile file, Box header) throws IOException {
        int offset = switch ((int) readUint(file, header, 0)) {
            case 0 -> 12;
            case 0x01000000 -> 20;
            default -> throw invalid("The MP4 timed metadata media header version is not qualified.");
        };
        long timescale = readUint(file, header, offset);
        if (timescale == 0) {
            throw invalid("The MP4 timed metadata has no valid media timescale.");
        }
        return new Clock(timescale, header, offset + 4);
    }

    private static void requireTerminalLayout(MettSampleDescription description, SampleSizes sizes, Timing timing,
                                              long declaredDuration, TimedMetadataProfile profile, List<Box> table,
                                              boolean edited)
            throws IOException {
        boolean qualified = description.isPunctual() ? sizes.count() == 1
                : profile == TimedMetadataProfile.PIXEL_MOTION_PHOTO && sizes.count() > 1;
        if (!qualified || edited || hasCompositionOffsets(table) || timing.duration() != declaredDuration) {
            throw invalid("The zero-duration MP4 metadata sample has unsupported timing or edits.");
        }
    }

    private static boolean hasCompositionOffsets(List<Box> table) {
        return table.stream().anyMatch(box -> box.type() == type("ctts") || box.type() == type("cslg"));
    }

    private static SampleSizes readSampleSizes(RandomAccessFile file, Box sizes, SampleBudget budget)
            throws IOException, InterruptedException {
        requireVersionZero(file, sizes);
        long fixedSize = readUint(file, sizes, 4);
        long count = readUint(file, sizes, 8);
        long sizeEntries = fixedSize == 0 ? count : 0;
        if (count == 0 || sizes.payloadLength() != 12 + sizeEntries * 4) {
            throw invalid("The QuickTime timed metadata sample sizes are incomplete.");
        }
        budget.addSamples(count);
        if (fixedSize != 0) {
            budget.addPayload(fixedSize, count);
        }
        for (long index = 0; index < sizeEntries; index++) {
            checkCancelled();
            budget.addPayload(Integer.toUnsignedLong(file.readInt()), 1);
        }
        return new SampleSizes(count, fixedSize, sizes);
    }

    private static Timing readSampleTimes(RandomAccessFile file, Box times, long expectedCount, boolean retainIntervals)
            throws IOException, InterruptedException {
        requireVersionZero(file, times);
        long entries = readUint(file, times, 4);
        if (entries == 0 || times.payloadLength() != 8 + entries * 8) {
            throw invalid("The QuickTime timed metadata timing table is incomplete.");
        }
        long count = 0;
        long duration = 0;
        long delta = 0;
        var intervals = retainIntervals ? new long[Math.toIntExact(expectedCount)] : new long[0];
        for (long index = 0; index < entries; index++) {
            checkCancelled();
            long samples = Integer.toUnsignedLong(file.readInt());
            delta = Integer.toUnsignedLong(file.readInt());
            if (samples == 0 || samples > expectedCount - count) {
                throw invalid("The QuickTime timed metadata timing table does not match the sample count.");
            }
            if (delta == 0 && (index != entries - 1 || samples != 1)) {
                throw invalid("A zero-duration metadata sample must be the single last sample of its track.");
            }
            if (retainIntervals) {
                Arrays.fill(intervals, (int) count, (int) (count + samples), delta);
            }
            count += samples;
            duration += samples * delta;
        }
        if (count != expectedCount) {
            throw invalid("The QuickTime timed metadata timing table does not match the sample count.");
        }
        return new Timing(duration, delta == 0, intervals);
    }

    private static ChunkOffsets readChunkOffsets(RandomAccessFile file, List<Box> table, long samples) throws IOException {
        var offsets = table.stream().filter(box -> box.type() == type("stco") || box.type() == type("co64")).toList();
        if (offsets.size() != 1) {
            throw invalid("The MP4 timed metadata requires one chunk offset table.");
        }
        var chunks = offsets.getFirst();
        requireVersionZero(file, chunks);
        long count = readUint(file, chunks, 4);
        int width = chunks.type() == type("co64") ? Long.BYTES : Integer.BYTES;
        if (count == 0 || count > samples || chunks.payloadLength() != 8 + count * width) {
            throw invalid("The MP4 timed metadata chunk offset table is incomplete.");
        }
        return new ChunkOffsets(count, width, chunks);
    }

    private static int lastChunkSize(RandomAccessFile file, Box mapping, long chunks, long sampleCount)
            throws IOException, InterruptedException {
        requireVersionZero(file, mapping);
        long entries = readUint(file, mapping, 4);
        if (entries == 0 || entries > chunks || mapping.payloadLength() != 8 + entries * 12) {
            throw invalid("The MP4 timed metadata has an invalid sample-to-chunk table.");
        }
        long mapped = 0;
        long first = 1;
        int samples = 0;
        for (long index = 0; index < entries; index++) {
            checkCancelled();
            long next = Integer.toUnsignedLong(file.readInt());
            int nextSamples = readChunkSampleCount(file, sampleCount, chunks, index == 0 ? 0 : first, next);
            mapped += (next - first) * samples;
            samples = nextSamples;
            first = next;
        }
        if (mapped + (chunks + 1 - first) * samples != sampleCount) {
            throw invalid("The MP4 timed metadata sample-to-chunk table does not cover the sample sizes.");
        }
        return samples;
    }

    private static int readChunkSampleCount(RandomAccessFile file, long sampleCount, long chunks, long previous, long first)
            throws IOException {
        long samples = Integer.toUnsignedLong(file.readInt());
        long description = Integer.toUnsignedLong(file.readInt());
        if ((previous == 0 && first != 1) || first <= previous || first > chunks
                || samples == 0 || samples > sampleCount || description != 1) {
            throw invalid("The MP4 timed metadata sample-to-chunk entry is outside the qualified layout.");
        }
        return Math.toIntExact(samples);
    }

    private static TerminalSample readTerminal(RandomAccessFile file, SampleSizes sizes, ChunkOffsets chunks,
                                               int lastChunkSize, Timing timing, Clock clock, List<Box> mediaData)
            throws IOException, InterruptedException {
        long chunk = chunks.lastOffset(file);
        long preceding = 0;
        for (long index = sizes.count() - lastChunkSize; index < sizes.count() - 1; index++) {
            checkCancelled();
            preceding += sizes.at(file, index);
        }
        int length = Math.toIntExact(sizes.at(file, sizes.count() - 1));
        if (!containsMediaBytes(mediaData, chunk, preceding + length)) {
            throw invalid("The zero-duration MP4 metadata sample lies outside its local media data.");
        }
        long offset = chunk + preceding;
        byte[] payload = new byte[length];
        file.seek(offset);
        file.readFully(payload);
        return new TerminalSample(offset, clock.timescale(), timing.duration(), payload);
    }

    static boolean containsMediaBytes(List<Box> mediaData, long position, long size) {
        return size > 0 && mediaData.stream()
                .anyMatch(data -> position >= data.payload() && position <= data.end() && size <= data.end() - position);
    }

    static void checkCancelled() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("QuickTime timed metadata processing cancelled");
        }
    }

    record Samples(long count, Optional<TerminalSample> terminal, Optional<QuickTimeSynchronizedMetadata> synchronizedTiming) {
        private Samples(long count, Optional<TerminalSample> terminal) {
            this(count, terminal, Optional.empty());
        }
    }

    record Clock(long timescale, Box header, int durationOffset) {
        private long duration(RandomAccessFile file) throws IOException {
            long firstWord = readUint(file, header, durationOffset);
            if (durationOffset == 16) {
                return firstWord;
            }
            if (firstWord > Integer.MAX_VALUE) {
                throw invalid("The MP4 timed metadata duration exceeds the qualified clock range.");
            }
            return (firstWord << 32) + readUint(file, header, durationOffset + Integer.BYTES);
        }
    }

    record TerminalSample(long offset, long timescale, long tick, byte[] payload) {
        int size() {
            return payload.length;
        }

        String hash() {
            try {
                return "SHA256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
            } catch (NoSuchAlgorithmException failure) {
                throw new IllegalStateException("SHA-256 is required by the Java runtime", failure);
            }
        }

        void addTo(ZipOutputStream zip, long trackId) throws IOException {
            var entry = new ZipEntry("data-tracks-raw/track-" + trackId + "-offset-" + offset + ".bin");
            entry.setTime(0L);
            zip.putNextEntry(entry);
            zip.write(payload);
            zip.closeEntry();
        }
    }

    private record Timing(long duration, boolean terminalZero, long[] intervals) { }

    private record SampleSizes(long count, long fixedSize, Box table) {
        private long at(RandomAccessFile file, long index) throws IOException {
            return fixedSize == 0 ? readUint(file, table, 12 + index * 4) : fixedSize;
        }
    }

    private record ChunkOffsets(long count, int width, Box table) {
        private long lastOffset(RandomAccessFile file) throws IOException {
            if (width == Integer.BYTES) {
                return readUint(file, table, 8 + (count - 1) * width);
            }
            file.seek(table.payload() + 8 + (count - 1) * width);
            return file.readLong();
        }
    }

    static final class SampleBudget {
        private long sampleCount;
        private long payloadBytes;

        private void addSamples(long count) throws IsoMediaBoxes.InvalidBox {
            sampleCount += count;
            if (sampleCount > MAX_SAMPLES) {
                throw invalid("The QuickTime timed metadata exceeds the total sample count limit.");
            }
        }

        private void addPayload(long size, long count) throws IsoMediaBoxes.InvalidBox {
            if (size == 0 || size > MAX_SAMPLE_BYTES) {
                throw invalid("A QuickTime timed metadata sample exceeds the size limit or is empty.");
            }
            payloadBytes += size * count;
            if (payloadBytes > MAX_PAYLOAD_BYTES) {
                throw invalid("The QuickTime timed metadata exceeds the total sample size limit.");
            }
        }
    }
}
