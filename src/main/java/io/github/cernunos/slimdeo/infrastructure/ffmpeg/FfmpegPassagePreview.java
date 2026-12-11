// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.List;
import io.github.cernunos.slimdeo.application.PassagePreview;
import io.github.cernunos.slimdeo.application.PassageReport;

/** Extracts a single bounded PNG per file without writing a thumbnail to disk. */
public final class FfmpegPassagePreview implements PassagePreview {
    private static final Duration FRAME_TIMEOUT = Duration.ofSeconds(60);
    private static final int MAX_WIDTH = 640;
    private static final int MAX_HEIGHT = 360;
    private static final long PNG_SIGNATURE = 0x89504E470D0A1A0AL;
    private static final int PNG_IHDR = 0x49484452;

    @Override
    public Comparison compare(Path source, Path output, PassageReport report, Position position)
            throws IOException, InterruptedException {
        Path reference = source.toAbsolutePath().normalize();
        Path candidate = output.toAbsolutePath().normalize();
        var sourceStamp = FileStamp.read(reference);
        var outputStamp = FileStamp.read(candidate);
        if (Files.isSameFile(reference, candidate)) {
            throw new IOException("The preview requires two separate videos.");
        }
        long lastInPassage = report.frameCount() - 1;
        long frameInPassage = switch (position) {
            case START -> 0;
            case MIDDLE -> lastInPassage / 2;
            case END -> lastInPassage;
        };
        long frame;
        Duration offset;
        try {
            frame = Math.addExact(report.firstFrame(), frameInPassage);
            offset = report.start().plus(report.duration().dividedBy(report.frameCount()).multipliedBy(frameInPassage));
        } catch (ArithmeticException invalidPassage) {
            throw new IOException("The preview frame is outside the supported range.", invalidPassage);
        }
        byte[] sourcePng = extract(reference, frame);
        byte[] outputPng = extract(candidate, frame);
        if (!sourceStamp.equals(FileStamp.read(reference)) || !outputStamp.equals(FileStamp.read(candidate))) {
            throw new IOException("A video changed while loading the preview.");
        }
        if (!ImageSize.read(sourcePng).equals(ImageSize.read(outputPng))) {
            throw new IOException("The preview images have different dimensions.");
        }
        return new Comparison(offset, sourcePng, outputPng);
    }

    private static byte[] extract(Path input, long frame) throws IOException, InterruptedException {
        // Use the same decoded index in both files. Container seek positions may differ with audio lead-in.
        // Recompute square-pixel dimensions for display while preserving the original display aspect ratio.
        String filter = "select=eq(n\\," + frame + "),"
                + "scale=w='clip(round(oh*dar),1," + MAX_WIDTH + ")':"
                + "h='clip(trunc(min(ih," + MAX_WIDTH + "/dar)),1," + MAX_HEIGHT + ")',setsar=1";
        return MediaCommands.runBytes(input.getParent(), List.of(
                "ffmpeg", "-hide_banner", "-nostdin", "-v", "error", "-xerror", "-filter_threads", "1",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-noautorotate", "-threads", "2", "-i", input.toString(),
                "-map", "0:V:0", "-vf", filter, "-fps_mode", "passthrough", "-frames:v", "1",
                "-pix_fmt", "rgb24", "-threads:v", "1", "-c:v", "png", "-f", "image2pipe", "pipe:1"),
                FRAME_TIMEOUT);
    }

    private record FileStamp(Object key, long bytes, FileTime modified, FileTime created) {
        static FileStamp read(Path file) throws IOException {
            BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isRegularFile()) {
                throw new IOException("The preview requires regular local videos.");
            }
            return new FileStamp(attributes.fileKey(), attributes.size(), attributes.lastModifiedTime(),
                    attributes.creationTime());
        }
    }

    private record ImageSize(int width, int height) {
        static ImageSize read(byte[] png) throws IOException {
            var header = ByteBuffer.wrap(png);
            if (png.length < 24 || header.getLong(0) != PNG_SIGNATURE || header.getInt(12) != PNG_IHDR) {
                throw new IOException("The requested video frame is unavailable.");
            }
            int width = header.getInt(16);
            int height = header.getInt(20);
            if (width < 1 || height < 1 || width > MAX_WIDTH || height > MAX_HEIGHT) {
                throw new IOException("The preview image is outside the supported size.");
            }
            return new ImageSize(width, height);
        }
    }
}
