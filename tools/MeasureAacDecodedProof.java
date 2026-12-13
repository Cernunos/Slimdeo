// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Measures the production AAC fallback against the usual successful candidate-only audio decode. */
public final class MeasureAacDecodedProof {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final BigDecimal MAX_TICK = new BigDecimal("0.001");
    private static final int RUNS = 5;

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: MeasureAacDecodedProof <source> <published-candidate>");
        }
        Path source = Path.of(args[0]).toRealPath();
        Path candidate = Path.of(args[1]).toRealPath();
        Path work = Files.createTempDirectory("slimdeo-aac-proof-time-");
        try {
            var before = clock(source, work);
            var after = clock(candidate, work);
            if (before.rate() != after.rate()) {
                throw new IllegalArgumentException("The qualified copy must retain the sample rate");
            }
            decodeCandidate(candidate, work);
            prove(source, candidate, work, before, after);
            double[] plain = new double[RUNS];
            double[] proof = new double[RUNS];
            double[] difference = new double[RUNS];
            for (int run = 0; run < RUNS; run++) {
                if (run % 2 == 0) {
                    plain[run] = decodeCandidate(candidate, work);
                    proof[run] = prove(source, candidate, work, before, after);
                } else {
                    proof[run] = prove(source, candidate, work, before, after);
                    plain[run] = decodeCandidate(candidate, work);
                }
                difference[run] = proof[run] - plain[run];
                System.out.printf(Locale.ROOT, "%d\t%.3f\t%.3f\t%+.3f%n", run + 1, plain[run], proof[run], difference[run]);
            }
            summarize("Décodage audio du candidat", plain);
            summarize("Preuve audio intégrale", proof);
            summarize("Écart apparié", difference);
        } finally {
            List<Path> paths;
            try (var files = Files.walk(work)) {
                paths = files.sorted(Comparator.reverseOrder()).toList();
            }
            for (Path path : paths) {
                Files.delete(path);
            }
        }
    }

    private static Clock clock(Path source, Path work) throws IOException, InterruptedException {
        Path report = work.resolve("clock.xml");
        MediaCommands.runToFile(work, List.of("ffprobe", "-v", "error", "-err_detect", "explode",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-show_entries", "stream=index,codec_type,time_base,sample_rate:frame=stream_index,pts",
                "-of", "xml", "-i", source.toString()), TIMEOUT, report);
        ProbeRows.Row video = null;
        ProbeRows.Row audio = null;
        try (var rows = new ProbeRows(report, "stream")) {
            for (var row = rows.next(); row != null; row = rows.next()) {
                if ("video".equals(row.field("codec_type"))) {
                    video = row;
                } else if ("audio".equals(row.field("codec_type"))) {
                    audio = row;
                }
            }
        }
        if (video == null || audio == null) {
            throw new IOException("Expected one video and one AAC stream");
        }
        long videoIndex = video.number("index");
        try (var rows = new ProbeRows(report, "frame")) {
            for (var row = rows.next(); row != null; row = rows.next()) {
                if (row.number("stream_index") == videoIndex) {
                    return new Clock(timeBase(video).multiply(BigDecimal.valueOf(row.number("pts"))),
                            timeBase(audio), Math.toIntExact(audio.number("sample_rate")));
                }
            }
        }
        throw new IOException("No decoded video frame in " + source);
    }

    private static BigDecimal timeBase(ProbeRows.Row row) throws IOException {
        String[] parts = row.field("time_base").split("/");
        if (parts.length != 2) {
            throw new IOException("Expected the stream time base");
        }
        return new BigDecimal(parts[0]).divide(new BigDecimal(parts[1]), MathContext.DECIMAL128);
    }

    private static double decodeCandidate(Path candidate, Path work) throws IOException, InterruptedException {
        long start = System.nanoTime();
        MediaCommands.run(work, List.of("ffmpeg", "-hide_banner", "-nostdin", "-v", "error", "-xerror",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-i", candidate.toString(), "-map", "0:a:0", "-f", "null", "-"), TIMEOUT);
        return elapsed(start);
    }

    private static double prove(Path source, Path candidate, Path work, Clock before, Clock after)
            throws IOException, InterruptedException {
        var tolerance = before.audioTimeBase().max(after.audioTimeBase()).min(MAX_TICK);
        long start = System.nanoTime();
        if (!AacDecodedProof.matches(source, candidate, work, before.videoOrigin(), after.videoOrigin(),
                before.audioTimeBase(), after.audioTimeBase(), tolerance, before.rate(), TIMEOUT)) {
            throw new AssertionError("The timed production proof did not qualify this pair");
        }
        return elapsed(start);
    }

    private static double elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000.0;
    }

    private static void summarize(String label, double[] times) {
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "%s · %.3f ms [%.3f–%.3f]%n",
                label, times[RUNS / 2], times[0], times[RUNS - 1]);
    }

    private record Clock(BigDecimal videoOrigin, BigDecimal audioTimeBase, int rate) {
    }
}
