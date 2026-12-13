// SPDX-License-Identifier: AGPL-3.0-only

import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Copies the actual analysis references from the synthetic 12.20-second VFR source before cleanup. */
class ExtractQuickTimeSampleReferences {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Expected the changing-density fixture and a new destination directory");
        }
        Path source = Path.of(args[0]).toRealPath();
        Path destination = Files.createDirectory(Path.of(args[1]).toAbsolutePath());
        Path scratch = Files.createDirectory(destination.resolve("analysis-work"));
        try (var samples = new FfmpegAv1Encoder().prepareSamples(source, Duration.ofMillis(12_200), scratch)) {
            try (var contents = Files.walk(scratch)) {
                List<Path> references = contents.filter(path -> path.getFileName().toString().matches("reference-\\d+\\.mkv"))
                        .sorted().toList();
                if (references.size() != 3) {
                    throw new IllegalStateException("Expected three references in the normal 12-second analysis");
                }
                for (Path reference : references) {
                    Files.copy(reference, destination.resolve(reference.getFileName()));
                }
            }
        }
    }
}
