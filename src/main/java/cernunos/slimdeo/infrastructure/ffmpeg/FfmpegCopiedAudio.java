// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.close;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.positiveDuration;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.time;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.timeBase;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.tolerance;

/** Verifies copied audio packets and obtains a decoded AAC proof when the first duration is absent. */
final class FfmpegCopiedAudio {
    private static final String PACKET_FIELDS = "packet=pts,duration,data_hash,flags"
            + ":packet_side_data=side_data_type,skip_samples,discard_padding,skip_reason,discard_reason";
    private static final Set<String> AAC_COPY_SAMPLE_RATES = Set.of("32000", "44100", "48000");

    private FfmpegCopiedAudio() {
    }

    static boolean matches(Path source, Path candidate, Path directory, Row original, Row converted,
                           BigDecimal sourceVideoOrigin, BigDecimal candidateVideoOrigin,
                           boolean verifyAacCopy, Duration timeout)
            throws IOException, InterruptedException {
        if (!audioProperties(original).equals(audioProperties(converted))
                || !original.disposition().equals(converted.disposition())
                || !original.sideData().equals(converted.sideData())) {
            return false;
        }
        Path originalReport = audioPacketReport(source, directory, "source-audio.xml", timeout);
        Path convertedReport = audioPacketReport(candidate, directory, "candidate-audio.xml", timeout);
        BigDecimal originalTimeBase = timeBase(original);
        BigDecimal candidateTimeBase = timeBase(converted);
        BigDecimal tolerance = tolerance(originalTimeBase, candidateTimeBase);
        var clocks = new Clocks(originalTimeBase, candidateTimeBase, sourceVideoOrigin, candidateVideoOrigin, tolerance);
        boolean needsDecodedProof;
        try (var originals = new ProbeRows(originalReport, "packet");
             var conversions = new ProbeRows(convertedReport, "packet")) {
            Row before = originals.next();
            Row after = conversions.next();
            if (!samePacket(before, after, clocks)) {
                return false;
            }
            needsDecodedProof = verifyAacCopy && (durationMissing(before) || durationMissing(after));
            if (needsDecodedProof) {
                if (!isStereoAac(converted) || !original.field("extradata_hash").matches("SHA256:[0-9a-f]{64}")) {
                    return false;
                }
                Row nextBefore = originals.next();
                Row nextAfter = conversions.next();
                if (!firstPacketBoundaryMatches(before, nextBefore, originalTimeBase, tolerance)
                        || !firstPacketBoundaryMatches(after, nextAfter, candidateTimeBase, tolerance)) {
                    return false;
                }
                before = nextBefore;
                after = nextAfter;
            } else {
                if (!samePacketDuration(before, after, originalTimeBase, candidateTimeBase, tolerance)) {
                    return false;
                }
                before = originals.next();
                after = conversions.next();
            }
            while (true) {
                if (before == null || after == null) {
                    if (before != null || after != null) {
                        return false;
                    }
                    break;
                }
                if (!samePacket(before, after, clocks)
                        || (verifyAacCopy && (durationMissing(before) || durationMissing(after)))
                        || !samePacketDuration(before, after, originalTimeBase, candidateTimeBase, tolerance)) {
                    return false;
                }
                before = originals.next();
                after = conversions.next();
            }
        }
        if (needsDecodedProof) {
            return AacDecodedProof.matches(source, candidate, directory, sourceVideoOrigin, candidateVideoOrigin,
                    originalTimeBase, candidateTimeBase, tolerance, Math.toIntExact(original.number("sample_rate")),
                    timeout);
        }
        MediaCommands.run(directory, List.of("ffmpeg", "-hide_banner", "-nostdin", "-v", "error", "-xerror",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-i", candidate.toAbsolutePath().toString(), "-map", "0:a:0",
                "-f", "null", "-"), timeout);
        return true;
    }

    private static boolean samePacket(Row before, Row after, Clocks clocks) throws IOException {
        if (before == null || after == null) {
            return false;
        }
        String originalHash = before.field("data_hash");
        return originalHash.startsWith("SHA256:") && originalHash.length() == 71
                && originalHash.equals(after.field("data_hash")) && before.field("flags").equals(after.field("flags"))
                && before.sideData().equals(after.sideData())
                && close(time(before.number("pts"), clocks.sourceBase()).subtract(clocks.sourceVideoOrigin()),
                        time(after.number("pts"), clocks.candidateBase()).subtract(clocks.candidateVideoOrigin()),
                        clocks.tolerance());
    }

    private static boolean samePacketDuration(Row before, Row after, BigDecimal originalTimeBase,
                                              BigDecimal candidateTimeBase, BigDecimal tolerance) throws IOException {
        return close(time(positiveDuration(before), originalTimeBase), time(positiveDuration(after), candidateTimeBase),
                tolerance);
    }

    private static boolean durationMissing(Row packet) {
        // The packet report requests duration. Zero, negative and malformed values are explicit reports.
        String duration = packet.fields().get("duration");
        return duration == null || "N/A".equals(duration);
    }

    static boolean firstPacketBoundaryMatches(Row first, Row next, BigDecimal timeBase, BigDecimal tolerance)
            throws IOException {
        if (next == null) {
            return false;
        }
        BigDecimal span = time(next.number("pts"), timeBase).subtract(time(first.number("pts"), timeBase));
        return span.signum() > 0 && (durationMissing(first)
                || close(time(positiveDuration(first), timeBase), span, tolerance));
    }

    private static Path audioPacketReport(Path input, Path directory, String fileName, Duration timeout)
            throws IOException, InterruptedException {
        Path report = directory.resolve(fileName);
        MediaCommands.runToFile(directory, List.of("ffprobe", "-v", "error", "-protocol_whitelist", "file",
                "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS, "-select_streams", "a:0", "-show_data_hash",
                "SHA256", "-show_entries", PACKET_FIELDS, "-of", "xml", "-i", input.toAbsolutePath().toString()),
                timeout, report);
        return report;
    }

    private static List<String> audioProperties(Row row) throws IOException {
        return List.of(row.field("codec_name"), row.field("sample_rate"), row.field("channels"),
                FfmpegAudio.layout(row, Math.toIntExact(row.number("channels"))), row.field("extradata_hash"));
    }

    static boolean isStereoAac(Row audio) {
        return "aac".equals(audio.field("codec_name")) && "LC".equals(audio.field("profile"))
                && "2".equals(audio.field("channels")) && "stereo".equals(audio.field("channel_layout"))
                && AAC_COPY_SAMPLE_RATES.contains(audio.field("sample_rate"));
    }

    private record Clocks(BigDecimal sourceBase, BigDecimal candidateBase, BigDecimal sourceVideoOrigin,
                          BigDecimal candidateVideoOrigin, BigDecimal tolerance) { }
}
