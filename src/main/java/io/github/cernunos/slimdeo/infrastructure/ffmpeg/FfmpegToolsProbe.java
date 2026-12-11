// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import io.github.cernunos.slimdeo.application.EncodingToolStatus;
import io.github.cernunos.slimdeo.application.EncodingToolsProbe;

/** Queries FFmpeg's own encoder and filter lists. */
public final class FfmpegToolsProbe implements EncodingToolsProbe {
    private static final long QUERY_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final int MAX_REPORT_BYTES = 256 * 1024;

    private final String executable;

    public FfmpegToolsProbe() {
        this("ffmpeg");
    }

    FfmpegToolsProbe(String executable) {
        this.executable = executable;
    }

    @Override
    public EncodingToolStatus inspect() throws IOException, InterruptedException {
        Process encoders;
        try {
            encoders = startQuery("-encoders");
        } catch (IOException cannotStart) {
            return new EncodingToolStatus(false, false, false);
        }

        boolean svtAv1 = listsFeature(readQuery(encoders, "-encoders"), "libsvtav1");
        boolean vmaf = listsFeature(readQuery(startQuery("-filters"), "-filters"), "libvmaf");
        return new EncodingToolStatus(true, svtAv1, vmaf);
    }

    private Process startQuery(String option) throws IOException {
        return new ProcessBuilder(executable, "-hide_banner", "-nostdin", option)
                .redirectErrorStream(true)
                .start();
    }

    private static String readQuery(Process process, String option) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + QUERY_TIMEOUT_NANOS;
        var readOutput = new FutureTask<>(() -> readBoundedReport(process.getInputStream()));
        try {
            process.getOutputStream().close();
            Thread.ofVirtual().start(readOutput);
            if (!process.waitFor(QUERY_TIMEOUT_NANOS, TimeUnit.NANOSECONDS)) {
                throw new IOException("FFmpeg " + option + " timed out");
            }
            byte[] output = readOutput.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (process.exitValue() != 0) {
                throw new IOException("FFmpeg " + option + " exited with code " + process.exitValue());
            }
            return new String(output, StandardCharsets.UTF_8);
        } catch (ExecutionException error) {
            throw new IOException("Could not read the FFmpeg " + option + " report", error.getCause());
        } catch (TimeoutException error) {
            throw new IOException("FFmpeg " + option + " report timed out", error);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
            readOutput.cancel(true);
        }
    }

    private static byte[] readBoundedReport(InputStream output) throws IOException {
        try (output) {
            byte[] report = output.readNBytes(MAX_REPORT_BYTES + 1);
            if (report.length > MAX_REPORT_BYTES) {
                throw new IOException("The FFmpeg report exceeds the diagnostic size limit");
            }
            return report;
        }
    }

    static boolean listsFeature(String report, String name) {
        // A feature row starts with capability flags followed by its exact registered name.
        return Pattern.compile("^\\h*[.A-Z]{2,6}\\h+" + Pattern.quote(name) + "\\h+", Pattern.MULTILINE)
                .matcher(report)
                .find();
    }
}
