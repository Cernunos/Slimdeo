// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import cernunos.slimdeo.domain.conversion.AudioMode;

/** Carries qualified QuickTime presentation metadata into the candidate without re-encoding its video. */
final class FfmpegQuickTimeDisplayMux {
    private FfmpegQuickTimeDisplayMux() {
    }

    @FunctionalInterface
    interface RasterEncoder {
        void encode(Path intermediate) throws IOException, InterruptedException;
    }

    record Terminal(BigDecimal frameOffset, BigDecimal duration, long frameCount) {
        Terminal {
            if (frameOffset.signum() < 0 || duration.signum() <= 0 || frameCount <= 0 || frameCount == Long.MAX_VALUE) {
                throw new IllegalArgumentException("Invalid terminal presentation in the source timeline");
            }
        }
    }

    static void encode(Path source, Path candidate, QuickTimeDisplay display, AudioMode audio, Duration timeout,
                       RasterEncoder encoder) throws IOException, InterruptedException {
        encode(source, candidate, display, audio, timeout, Optional.empty(), encoder);
    }

    static void encode(Path source, Path candidate, QuickTimeDisplay display, AudioMode audio, Duration timeout,
                       Optional<Terminal> terminal, RasterEncoder encoder) throws IOException, InterruptedException {
        Path workspace = candidate.toAbsolutePath().getParent();
        try (var temporary = new RemuxFiles()) {
            // The native encoder creates this new file with -n in the private workspace.
            Path raster = workspace.resolve("raster-" + UUID.randomUUID() + ".mp4");
            temporary.paths.add(raster);
            encoder.encode(raster);
            if (Files.isSameFile(source, raster)) {
                throw new IOException("The encoded raster is still a link to the original video.");
            }
            Av1RasterMp4.setDisplay(raster, display);

            var command = new ArrayList<>(List.of("ffmpeg", "-nostdin", "-hide_banner", "-v", "error", "-xerror",
                    "-n", "-copyts", "-start_at_zero", "-protocol_whitelist", "file", "-format_whitelist",
                    MediaCommands.AV1_INPUT_FORMATS, "-apply_cropping", "codec", "-noautorotate", "-i", raster.toString(),
                    "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS, "-noautorotate",
                    "-i", source.toAbsolutePath().toString(), "-map", "0:V:0", "-map", "1:a:0?", "-map_metadata", "1",
                    "-map_metadata:s:v:0", "1:s:v:0", "-c:v", "copy"));
            if (terminal.isPresent()) {
                Path report = Files.createTempFile(workspace, "raster-packets-", ".xml");
                temporary.paths.add(report);
                command.addAll(FfmpegQuickTimeTerminal.options(raster, report, terminal.orElseThrow()));
                Files.delete(report);
            }
            command.addAll(FfmpegAudio.encodingArguments(source, workspace, audio, timeout));
            temporary.paths.addAll(FfmpegCameraTracks.addOutputOptions(command, source, workspace, false));
            command.addAll(List.of("-f", "matroska", candidate.toAbsolutePath().toString()));
            MediaCommands.run(workspace, command, timeout);
        }
    }

    private static final class RemuxFiles implements AutoCloseable {
        private final List<Path> paths = new ArrayList<>();

        @Override
        public void close() throws IOException {
            IOException firstFailure = null;
            for (Path path : paths) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException failure) {
                    if (firstFailure == null) {
                        firstFailure = failure;
                    } else {
                        firstFailure.addSuppressed(failure);
                    }
                }
            }
            if (firstFailure != null) {
                throw firstFailure;
            }
        }
    }
}
