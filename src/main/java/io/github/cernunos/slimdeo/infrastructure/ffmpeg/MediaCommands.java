// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;
import io.github.cernunos.slimdeo.application.ConversionFailure;
import io.github.cernunos.slimdeo.infrastructure.files.WorkspaceMediaCommand;

/** Runs the native media tools directly, with cancellation and bounded diagnostics. */
final class MediaCommands {
    // Excludes playlists and image sequences whose bytes live outside the fingerprinted source file.
    static final String AV1_INPUT_FORMATS = "matroska,webm,mov,mp4,m4a,3gp,3g2,mj2,avi,asf";

    private static final int MAX_OUTPUT_BYTES = 1024 * 1024;
    private static final int MAX_ERROR_BYTES = 8192;
    private static final long PROGRESS_POLL_NANOS = Duration.ofMillis(200).toNanos();

    private MediaCommands() {
    }

    static String run(Path workingDirectory, List<String> command, Duration timeout)
            throws IOException, InterruptedException {
        return new String(runBytes(workingDirectory, command, timeout), StandardCharsets.UTF_8);
    }

    static byte[] runBytes(Path workingDirectory, List<String> command, Duration timeout)
            throws IOException, InterruptedException {
        return execute(workingDirectory, command, timeout, ProcessBuilder.Redirect.PIPE, MediaCommands::readOutput, null);
    }

    /** Counts the complete stdout stream without keeping its contents. */
    static long countOutput(Path workingDirectory, List<String> command, Duration timeout, long maximumBytes)
            throws IOException, InterruptedException {
        if (maximumBytes < 0) {
            throw new IllegalArgumentException("The media output byte limit cannot be negative");
        }
        return execute(workingDirectory, command, timeout, ProcessBuilder.Redirect.PIPE,
                input -> countBytes(input, maximumBytes), null);
    }

    /** Measures the complete binary stdout stream without keeping the contents. */
    static OutputDigest hashOutput(Path workingDirectory, List<String> command, Duration timeout)
            throws IOException, InterruptedException {
        return execute(workingDirectory, command, timeout, ProcessBuilder.Redirect.PIPE, MediaCommands::digestOutput, null);
    }

    record OutputDigest(long bytes, String sha256) {
    }

    static void runToFile(Path workingDirectory, List<String> command, Duration timeout, Path output)
            throws IOException, InterruptedException {
        execute(workingDirectory, command, timeout, ProcessBuilder.Redirect.to(output.toAbsolutePath().toFile()),
                MediaCommands::readOutput, null);
    }

    /** Uses stdout only for FFmpeg's key/value progress stream. */
    static void runReportingFrames(Path workingDirectory, List<String> command, Duration timeout,
                                    LongConsumer processedFrames) throws IOException, InterruptedException {
        var reportingCommand = new ArrayList<>(command);
        reportingCommand.addAll(1, List.of("-nostats", "-progress", "pipe:1", "-stats_period", "0.5"));
        var updates = new FrameUpdates(processedFrames);
        execute(workingDirectory, reportingCommand, timeout, ProcessBuilder.Redirect.PIPE,
                updates::read, updates);
    }

    @FunctionalInterface
    private interface OutputReader<T> {
        T read(InputStream input) throws IOException;
    }

    private static <T> T execute(Path workingDirectory, List<String> command, Duration timeout,
                                 ProcessBuilder.Redirect outputRedirect, OutputReader<T> outputReader, FrameUpdates updates)
            throws IOException, InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        try (var workspaceCommand = WorkspaceMediaCommand.open(workingDirectory)) {
            Process process = new ProcessBuilder(absoluteCommand(command))
                    .directory(workingDirectory.toFile())
                    .redirectOutput(outputRedirect)
                    .start();
            try {
                workspaceCommand.started(process);
                return collect(process, command, timeout, deadline, outputReader, updates);
            } finally {
                stop(process);
            }
        }
    }

    private static <T> T collect(Process process, List<String> command, Duration timeout, long deadline,
                                 OutputReader<T> outputReader, FrameUpdates updates) throws IOException, InterruptedException {
        var stdout = new FutureTask<>(() -> outputReader.read(process.getInputStream()));
        var stderr = new FutureTask<>(() -> readDiagnostic(process.getErrorStream()));
        try {
            process.getOutputStream().close();
            Thread.ofVirtual().start(stdout);
            Thread.ofVirtual().start(stderr);
            waitFor(process, deadline, updates);
            var diagnostic = stderr.get(remaining(deadline), TimeUnit.NANOSECONDS);
            if (process.exitValue() != 0) {
                var context = diagnostic.isBlank() ? "" : "\n" + diagnostic;
                throw new IOException(command.getFirst() + " exited with code " + process.exitValue() + context);
            }
            T output = stdout.get(remaining(deadline), TimeUnit.NANOSECONDS);
            if (updates != null) {
                updates.publishLatest();
            }
            return output;
        } catch (ExecutionException error) {
            throw new IOException("Could not read the " + command.getFirst() + " output", error.getCause());
        } catch (TimeoutException error) {
            var failure = new IOException(command.getFirst() + " timed out after " + timeout, error);
            throw ConversionFailure.operation(ConversionFailure.Reason.TIMEOUT, failure);
        } finally {
            stdout.cancel(true);
            stderr.cancel(true);
        }
    }

    private static void waitFor(Process process, long deadline, FrameUpdates updates)
            throws InterruptedException, TimeoutException {
        if (updates == null) {
            if (!process.waitFor(remaining(deadline), TimeUnit.NANOSECONDS)) {
                throw new TimeoutException();
            }
            return;
        }
        while (!process.waitFor(Math.min(remaining(deadline), PROGRESS_POLL_NANOS), TimeUnit.NANOSECONDS)) {
            if (remaining(deadline) == 0) {
                throw new TimeoutException();
            }
            updates.publishLatest();
        }
    }

    /** The pipe reader coalesces updates. Only the job thread calls the observer. */
    private static final class FrameUpdates {
        private final LongConsumer observer;
        private final AtomicLong latest = new AtomicLong(-1);
        private long published = -1;

        private FrameUpdates(LongConsumer observer) {
            this.observer = observer;
        }

        Void read(InputStream input) throws IOException {
            FfmpegFrameProgress.read(input, count -> latest.accumulateAndGet(count, Math::max));
            return null;
        }

        void publishLatest() throws InterruptedException {
            long count = latest.get();
            if (count > published) {
                published = count;
                observer.accept(count);
            }
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
        }
    }

    private static List<String> absoluteCommand(List<String> command) throws IOException {
        String tool = command.getFirst();
        if (Path.of(tool).isAbsolute()) {
            return command;
        }
        MediaExecutables executables = MediaExecutables.installed();
        var executable = switch (tool) {
            case "ffmpeg" -> executables.ffmpeg();
            case "ffprobe" -> executables.ffprobe();
            default -> throw new IOException("Unrecognised media tool: " + tool);
        };
        var resolved = new ArrayList<>(command);
        resolved.set(0, executable.orElseThrow(() -> new IOException(tool + (MediaExecutables.usesBundledTools()
                ? " is missing from this Slimdeo installation" : " not found on PATH"))).toString());
        return resolved;
    }

    private static long remaining(long deadline) {
        return Math.max(0, deadline - System.nanoTime());
    }

    private static byte[] readOutput(InputStream input) throws IOException {
        try (input) {
            byte[] output = input.readNBytes(MAX_OUTPUT_BYTES + 1);
            if (output.length > MAX_OUTPUT_BYTES) {
                throw new IOException("The media tool output exceeds the size limit");
            }
            return output;
        }
    }

    private static long countBytes(InputStream input, long maximumBytes) throws IOException {
        try (input) {
            byte[] buffer = new byte[8192];
            long total = 0;
            while (true) {
                long remaining = maximumBytes - total;
                // Look for EOF one byte beyond the limit without overflowing a long count.
                int requested = remaining >= buffer.length ? buffer.length : (int) remaining + 1;
                int available = input.read(buffer, 0, requested);
                if (available < 0) {
                    return total;
                }
                if (available > remaining) {
                    throw new IOException("The media tool output exceeds the size limit");
                }
                total += available;
            }
        }
    }

    private static OutputDigest digestOutput(InputStream input) throws IOException {
        try (input) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            long total = 0;
            for (int available; (available = input.read(buffer)) != -1;) {
                total = Math.addExact(total, available);
                digest.update(buffer, 0, available);
            }
            return new OutputDigest(total, HexFormat.of().formatHex(digest.digest()));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("The Java runtime does not provide SHA-256", missing);
        } catch (ArithmeticException tooLarge) {
            throw new IOException("The native media output size cannot be represented", tooLarge);
        }
    }

    private static String readDiagnostic(InputStream input) throws IOException {
        try (input) {
            byte[] prefix = input.readNBytes(MAX_ERROR_BYTES);
            input.transferTo(OutputStream.nullOutputStream());
            return new String(prefix, StandardCharsets.UTF_8).strip();
        }
    }

    private static void stop(Process process) {
        if (process.isAlive()) {
            process.destroyForcibly();
            try {
                process.waitFor(5, TimeUnit.SECONDS);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
