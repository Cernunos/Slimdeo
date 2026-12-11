// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import io.github.cernunos.slimdeo.application.EncodingToolStatus;
import io.github.cernunos.slimdeo.application.EncodingToolsProbe;

/** Identifies the media tools and checks FFmpeg's encoder and filter lists. */
public final class FfmpegToolsProbe implements EncodingToolsProbe {
    private static final Duration QUERY_TIMEOUT = Duration.ofSeconds(10);
    private static final Path WORKING_DIRECTORY = Path.of("").toAbsolutePath();

    private final MediaExecutables executables;

    public FfmpegToolsProbe() {
        this(MediaExecutables.installed());
    }

    FfmpegToolsProbe(MediaExecutables executables) {
        this.executables = executables;
    }

    @Override
    public EncodingToolStatus inspect() throws IOException, InterruptedException {
        var ffmpegVersion = version(executables.ffmpeg(), "ffmpeg");
        var ffprobeVersion = version(executables.ffprobe(), "ffprobe");
        if (ffmpegVersion.isEmpty()) {
            return new EncodingToolStatus(ffmpegVersion, ffprobeVersion, false, false);
        }

        var ffmpeg = executables.ffmpeg().orElseThrow().toString();
        boolean svtAv1 = listsFeature(query(List.of(ffmpeg, "-hide_banner", "-nostdin", "-encoders")), "libsvtav1");
        boolean vmaf = listsFeature(query(List.of(ffmpeg, "-hide_banner", "-nostdin", "-filters")), "libvmaf");
        return new EncodingToolStatus(ffmpegVersion, ffprobeVersion, svtAv1, vmaf);
    }

    private static Optional<String> version(Optional<Path> executable, String tool)
            throws IOException, InterruptedException {
        var installed = executable.filter(Files::isRegularFile).filter(Files::isExecutable);
        if (installed.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(reportedVersion(tool, query(List.of(installed.orElseThrow().toString(), "-version"))));
    }

    private static String query(List<String> command) throws IOException, InterruptedException {
        return MediaCommands.run(WORKING_DIRECTORY, command, QUERY_TIMEOUT);
    }

    static String reportedVersion(String tool, String report) throws IOException {
        var firstLine = report.lines().findFirst().orElse("").strip();
        var fields = firstLine.split("\\s+", 4);
        if (fields.length < 3 || !fields[0].equals(tool) || !fields[1].equals("version")) {
            throw new IOException("Unrecognised " + tool + " version report");
        }
        return fields[2];
    }

    static boolean listsFeature(String report, String name) {
        // A feature row starts with capability flags followed by its exact registered name.
        return Pattern.compile("^\\h*[.A-Z]{2,6}\\h+" + Pattern.quote(name) + "\\h+", Pattern.MULTILINE)
                .matcher(report)
                .find();
    }
}
