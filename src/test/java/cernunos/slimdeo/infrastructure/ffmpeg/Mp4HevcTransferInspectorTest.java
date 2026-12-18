// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.inspection.ColorTransferConflict;
import cernunos.slimdeo.application.inspection.ColorTransferConflict.Transfer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.type;
import static cernunos.slimdeo.infrastructure.ffmpeg.TimedMetadataTestMedia.indexOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Mp4HevcTransferInspectorTest {
    private static final String FIXTURE = "pixel-single-mett-slow-motion.mp4.gz.b64";
    private static final Mp4ColorSignal DECLARED = new Mp4ColorSignal(1, 1, 1, true);

    @TempDir
    Path directory;

    @Test
    void usesTheSpsWhenTraceIsEmptyOrUnavailable() throws Exception {
        Path source = new TimedMetadataTestMedia(directory).source(FIXTURE, "source.mp4");
        assertEquals(Optional.of(DECLARED),
                Mp4HevcTransferInspector.readBitstream(source, "hvc1", Optional::empty));
        assertEquals(Optional.of(DECLARED),
                Mp4HevcTransferInspector.readBitstream(source, "hvc1", () -> {
                    throw new IOException("Trace unavailable");
                }));
    }

    @Test
    void preservesTheNativeSignalAndCancellation() throws Exception {
        Path source = new TimedMetadataTestMedia(directory).source(FIXTURE, "source.mp4");
        var nativeColor = Optional.of(new Mp4ColorSignal(1, 13, 1, true));

        assertEquals(nativeColor, Mp4HevcTransferInspector.readBitstream(source, "hvc1", () -> nativeColor));
        assertThrows(InterruptedException.class,
                () -> Mp4HevcTransferInspector.readBitstream(source, "hvc1", () -> {
                    throw new InterruptedException();
                }));
    }

    @Test
    void reportsTheTransferConflictWhenTheNativeWorkingDirectoryIsUnavailable() throws Exception {
        Path source = new TimedMetadataTestMedia(directory).source(FIXTURE, "conflict.mp4");
        byte[] bytes = Files.readAllBytes(source);
        ByteBuffer.wrap(bytes).putShort(indexOf(bytes, "nclx", 0) + 6, (short) Transfer.SRGB.cicp());
        Files.write(source, bytes);

        assertEquals(Optional.of(new ColorTransferConflict(Transfer.SRGB, Transfer.BT709)),
                Mp4HevcTransferInspector.inspect(source, directory.resolve("missing"), "hevc", "hvc1", List.of("mett")));
    }

    @Test
    void requiresAnIndependentSpsAndPreservesTheNativeFailureWithoutOne() throws Exception {
        Path source = new TimedMetadataTestMedia(directory).source(FIXTURE, "missing-config.mp4");
        byte[] bytes = Files.readAllBytes(source);
        ByteBuffer.wrap(bytes).putInt(indexOf(bytes, "hvcC", 0), type("free"));
        Files.write(source, bytes);
        var nativeFailure = new IOException("Trace unavailable");

        assertEquals(Optional.empty(), Mp4HevcTransferInspector.readBitstream(source, "hvc1", Optional::empty));
        assertSame(nativeFailure, assertThrows(IOException.class,
                () -> Mp4HevcTransferInspector.readBitstream(source, "hvc1", () -> {
                    throw nativeFailure;
                })));
    }
}
