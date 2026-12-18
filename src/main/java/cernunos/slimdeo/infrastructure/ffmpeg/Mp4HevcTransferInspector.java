// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.application.inspection.ColorTransferConflict;
import cernunos.slimdeo.application.inspection.ColorTransferConflict.Transfer;

/** Compares independent SDR declarations for the one-track MP4 timed-metadata layout. */
public final class Mp4HevcTransferInspector {
    private static final Mp4ColorSignal LIMITED_SRGB = new Mp4ColorSignal(1, Transfer.SRGB.cicp(), 1, false);

    private Mp4HevcTransferInspector() { }

    public static Optional<ColorTransferConflict> inspect(Path source, Path directory, String codec, String sampleEntry,
                                                          List<String> dataTags) throws InterruptedException {
        if (!"hevc".equals(codec) || !"hvc1".equals(sampleEntry)
                || !dataTags.equals(List.of(TimedMetadataProfile.PIXEL_SLOW_MOTION.tag()))) {
            return Optional.empty();
        }
        try {
            var container = QuickTimeDisplayBoxes.readMp4Color(source, sampleEntry)
                    .filter(color -> color.hasBt709PrimariesAndMatrix() && supportedTransfer(color).isPresent());
            if (container.isEmpty()) {
                return Optional.empty();
            }
            return conflict(container.orElseThrow(), readBitstream(source, directory, sampleEntry));
        } catch (IOException unavailable) {
            // This supplementary observation leaves the existing source verification responsible for unreadable signals.
            return Optional.empty();
        }
    }

    static void requireLimitedSrgb(Path source, Path directory, String sampleEntry)
            throws IOException, InterruptedException {
        var container = QuickTimeDisplayBoxes.readMp4Color(source, sampleEntry);
        var bitstream = readBitstream(source, directory, sampleEntry);
        if (container.flatMap(color -> conflict(color, bitstream)).isPresent()) {
            throw transferConflict();
        }
        if (container.filter(LIMITED_SRGB::equals).isEmpty() || bitstream.filter(LIMITED_SRGB::equals).isEmpty()) {
            throw new UnsupportedSourceException(Reason.MP4_COLOR_DECLARATION,
                    "The MP4 sample entry and HEVC parameters must both declare limited-range sRGB with BT.709 primaries and matrix.");
        }
    }

    static UnsupportedSourceException transferConflict() {
        return new UnsupportedSourceException(Reason.MP4_TRANSFER_CONFLICT,
                "The MP4 sample entry and HEVC parameters declare different BT.709 and sRGB transfers.");
    }

    private static Optional<Mp4ColorSignal> readBitstream(Path source, Path directory, String sampleEntry)
            throws IOException, InterruptedException {
        return readBitstream(source, sampleEntry, () -> traceBitstream(source, directory));
    }

    @FunctionalInterface
    interface NativeTrace {
        Optional<Mp4ColorSignal> read() throws IOException, InterruptedException;
    }

    static Optional<Mp4ColorSignal> readBitstream(Path source, String sampleEntry, NativeTrace trace)
            throws IOException, InterruptedException {
        Optional<Mp4ColorSignal> signal;
        try {
            signal = trace.read();
        } catch (IOException unavailable) {
            return readAfterNativeFailure(source, sampleEntry, unavailable);
        }
        return signal.isPresent() ? signal : readPortableSignal(source, sampleEntry);
    }

    private static Optional<Mp4ColorSignal> readAfterNativeFailure(Path source, String sampleEntry, IOException nativeFailure)
            throws IOException, InterruptedException {
        try {
            var fallback = readPortableSignal(source, sampleEntry);
            if (fallback.isPresent()) {
                return fallback;
            }
        } catch (IOException fallbackFailure) {
            nativeFailure.addSuppressed(fallbackFailure);
        }
        throw nativeFailure;
    }

    private static Optional<Mp4ColorSignal> readPortableSignal(Path source, String sampleEntry)
            throws IOException, InterruptedException {
        return QuickTimeDisplayBoxes.readHevcConfiguration(source, sampleEntry).flatMap(HevcSpsColor::read);
    }

    private static Optional<Mp4ColorSignal> traceBitstream(Path source, Path directory)
            throws IOException, InterruptedException {
        var command = List.of("ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "repeat+level+info", "-xerror",
                "-probesize", "2097152", "-analyzeduration", "1500000", "-max_probe_packets", "64",
                "-max_alloc", "33554432", "-protocol_whitelist", "file", "-f", "mov", "-i", source.toAbsolutePath().toString(),
                "-map", "0:v:0", "-c:v", "copy", "-bsf:v", "trace_headers", "-frames:v", "0", "-f", "null", "-");
        return HevcConfigurationColor.fromTrace(MediaCommands.runWithDiagnostics(directory, command,
                Duration.ofSeconds(5)).diagnostics());
    }

    private static Optional<ColorTransferConflict> conflict(Mp4ColorSignal container, Optional<Mp4ColorSignal> bitstream) {
        return bitstream.filter(color -> color.hasBt709PrimariesAndMatrix() && container.fullRange() == color.fullRange())
                .flatMap(Mp4HevcTransferInspector::supportedTransfer)
                .flatMap(coded -> supportedTransfer(container).filter(declared -> declared != coded)
                        .map(declared -> new ColorTransferConflict(declared, coded)));
    }

    private static Optional<Transfer> supportedTransfer(Mp4ColorSignal color) {
        return Arrays.stream(Transfer.values()).filter(transfer -> transfer.cicp() == color.transfer()).findFirst();
    }
}
