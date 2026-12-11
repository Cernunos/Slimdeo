// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Runs the native media tools directly, with cancellation and bounded diagnostics. */
final class MediaCommands {
    // Excludes playlists and image sequences whose bytes live outside the fingerprinted source file.
    static final String AV1_INPUT_FORMATS = "matroska,webm,mov,mp4,m4a,3gp,3g2,mj2";

    private static final int MAX_OUTPUT_BYTES = 1024 * 1024;
    private static final int MAX_ERROR_BYTES = 8192;

    private MediaCommands() {
    }

    static String run(Path workingDirectory, List<String> command, Duration timeout)
            throws IOException, InterruptedException {
        return new String(runBytes(workingDirectory, command, timeout), StandardCharsets.UTF_8);
    }

    static byte[] runBytes(Path workingDirectory, List<String> command, Duration timeout)
            throws IOException, InterruptedException {
        return execute(workingDirectory, command, timeout, ProcessBuilder.Redirect.PIPE);
    }

    static void runToFile(Path workingDirectory, List<String> command, Duration timeout, Path output)
            throws IOException, InterruptedException {
        execute(workingDirectory, command, timeout, ProcessBuilder.Redirect.to(output.toAbsolutePath().toFile()));
    }

    private static byte[] execute(Path workingDirectory, List<String> command, Duration timeout,
                                  ProcessBuilder.Redirect outputRedirect) throws IOException, InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        Process process = new ProcessBuilder(absoluteCommand(command))
                .directory(workingDirectory.toFile())
                .redirectOutput(outputRedirect)
                .start();
        var stdout = new FutureTask<>(() -> readOutput(process.getInputStream()));
        var stderr = new FutureTask<>(() -> readDiagnostic(process.getErrorStream()));
        try {
            process.getOutputStream().close();
            Thread.ofVirtual().start(stdout);
            Thread.ofVirtual().start(stderr);
            if (!process.waitFor(remaining(deadline), TimeUnit.NANOSECONDS)) {
                throw new TimeoutException();
            }
            var diagnostic = stderr.get(remaining(deadline), TimeUnit.NANOSECONDS);
            if (process.exitValue() != 0) {
                var context = diagnostic.isBlank() ? "" : "\n" + diagnostic;
                throw new IOException(command.getFirst() + " exited with code " + process.exitValue() + context);
            }
            return stdout.get(remaining(deadline), TimeUnit.NANOSECONDS);
        } catch (ExecutionException error) {
            throw new IOException("Could not read the " + command.getFirst() + " output", error.getCause());
        } catch (TimeoutException error) {
            throw new IOException(command.getFirst() + " timed out after " + timeout, error);
        } finally {
            stop(process);
            stdout.cancel(true);
            stderr.cancel(true);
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
