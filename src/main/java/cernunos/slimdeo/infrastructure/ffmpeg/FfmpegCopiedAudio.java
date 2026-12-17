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
    private static final Set<String> AAC_ANALYSIS_SAMPLE_RATES = Set.of("32000", "44100", "48000");

    enum Proof {
        STANDARD, AAC_MP4_OR_MATROSKA, AAC_PACKET_CLOCK
    }

    private enum PacketEvidence {
        MISMATCH, MATCH, DECODE_FIRST_PACKET
    }

    private FfmpegCopiedAudio() {
    }

    static boolean matches(Path source, Path candidate, Path directory, Row original, Row converted,
                           BigDecimal sourceVideoOrigin, BigDecimal candidateVideoOrigin,
                           Proof proof, Duration timeout)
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
        if (proof == Proof.AAC_PACKET_CLOCK) {
            return isStereoAac(original) && isStereoAac(converted)
                    && original.field("extradata_hash").matches("SHA256:[0-9a-f]{64}")
                    && matchesPacketClock(originalReport, convertedReport, clocks)
                    && AacDecodedProof.matches(source, candidate, directory, sourceVideoOrigin, candidateVideoOrigin,
                            originalTimeBase, candidateTimeBase, tolerance, Math.toIntExact(original.number("sample_rate")),
                            timeout, AacDecodedProof.SourceDuration.PACKET_BOUNDARIES);
        }
        return matchesRegular(source, candidate, directory, original, converted, originalReport, convertedReport,
                clocks, proof == Proof.AAC_MP4_OR_MATROSKA, timeout);
    }

    private static boolean matchesRegular(Path source, Path candidate, Path directory, Row original, Row converted,
                                          Path originalReport, Path convertedReport, Clocks clocks,
                                          boolean verifyAacCopy, Duration timeout)
            throws IOException, InterruptedException {
        boolean eligible = isStereoAac(converted) && original.field("extradata_hash").matches("SHA256:[0-9a-f]{64}");
        var evidence = regularPacketEvidence(originalReport, convertedReport, clocks, verifyAacCopy, eligible);
        if (evidence == PacketEvidence.MISMATCH) {
            return false;
        }
        if (evidence == PacketEvidence.DECODE_FIRST_PACKET) {
            return AacDecodedProof.matches(source, candidate, directory, clocks.sourceVideoOrigin(), clocks.candidateVideoOrigin(),
                    clocks.sourceBase(), clocks.candidateBase(), clocks.tolerance(),
                    Math.toIntExact(original.number("sample_rate")), timeout);
        }
        MediaCommands.run(directory, List.of("ffmpeg", "-hide_banner", "-nostdin", "-v", "error", "-xerror",
                "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-i", candidate.toAbsolutePath().toString(), "-map", "0:a:0",
                "-f", "null", "-"), timeout);
        return true;
    }

    private static PacketEvidence regularPacketEvidence(Path originalReport, Path convertedReport, Clocks clocks,
                                                        boolean verifyAacCopy, boolean decodedProofEligible)
            throws IOException, InterruptedException {
        try (var originals = new ProbeRows(originalReport, "packet");
             var conversions = new ProbeRows(convertedReport, "packet")) {
            Row before = originals.next();
            Row after = conversions.next();
            if (!samePacket(before, after, clocks)) {
                return PacketEvidence.MISMATCH;
            }
            boolean needsDecodedProof = verifyAacCopy && (durationMissing(before) || durationMissing(after));
            Row nextBefore = originals.next();
            Row nextAfter = conversions.next();
            if (!matchesFirstPacket(before, after, nextBefore, nextAfter, clocks, needsDecodedProof, decodedProofEligible)
                    || !matchesRemainingPackets(originals, conversions, nextBefore, nextAfter, clocks, verifyAacCopy)) {
                return PacketEvidence.MISMATCH;
            }
            return needsDecodedProof ? PacketEvidence.DECODE_FIRST_PACKET : PacketEvidence.MATCH;
        }
    }

    private static boolean matchesFirstPacket(Row before, Row after, Row nextBefore, Row nextAfter,
                                              Clocks clocks, boolean needsDecodedProof, boolean decodedProofEligible)
            throws IOException {
        if (needsDecodedProof) {
            return decodedProofEligible && firstPacketBoundaryMatches(before, nextBefore, clocks.sourceBase(), clocks.tolerance())
                    && firstPacketBoundaryMatches(after, nextAfter, clocks.candidateBase(), clocks.tolerance());
        }
        return samePacketDuration(before, after, clocks.sourceBase(), clocks.candidateBase(), clocks.tolerance());
    }

    private static boolean matchesRemainingPackets(ProbeRows originals, ProbeRows conversions, Row before, Row after,
                                                   Clocks clocks, boolean verifyAacCopy)
            throws IOException, InterruptedException {
        while (before != null && after != null) {
            if (!samePacket(before, after, clocks)
                    || (verifyAacCopy && (durationMissing(before) || durationMissing(after)))
                    || !samePacketDuration(before, after, clocks.sourceBase(), clocks.candidateBase(), clocks.tolerance())) {
                return false;
            }
            before = originals.next();
            after = conversions.next();
        }
        return before == null && after == null;
    }

    private static boolean matchesPacketClock(Path originalReport, Path convertedReport, Clocks clocks)
            throws IOException, InterruptedException {
        try (var originals = new ProbeRows(originalReport, "packet");
             var conversions = new ProbeRows(convertedReport, "packet")) {
            Row before = originals.next();
            Row after = conversions.next();
            if (before == null) {
                return false;
            }
            boolean first = true;
            while (before != null && after != null) {
                Row next = originals.next();
                if (!samePacket(before, after, clocks) || !coversSourceInterval(before, next, clocks.sourceBase())
                        || !validCandidateDuration(after, first && next != null)) {
                    return false;
                }
                before = next;
                after = conversions.next();
                first = false;
            }
            return before == null && after == null;
        }
    }

    private static boolean validCandidateDuration(Row packet, boolean mayBeMissing) throws IOException {
        return (mayBeMissing && durationMissing(packet)) || packet.number("duration") > 0;
    }

    private static boolean coversSourceInterval(Row frame, Row next, BigDecimal base) throws IOException {
        var duration = time(positiveDuration(frame), base);
        if (next == null) {
            return true;
        }
        // MP4 stores the distance to the next packet, including capture pauses. Matroska stores the
        // packet timestamps separately from AAC's decoded sample count. Check both kinds of evidence.
        var interval = time(Math.subtractExact(next.number("pts"), frame.number("pts")), base);
        return interval.signum() > 0 && close(duration, interval, tolerance(base));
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
        return hasStereoAacLayout(audio) && (AAC_ANALYSIS_SAMPLE_RATES.contains(audio.field("sample_rate"))
                || "24000".equals(audio.field("sample_rate")));
    }

    static boolean isStereoAacForAnalysis(Row audio) {
        return hasStereoAacLayout(audio) && AAC_ANALYSIS_SAMPLE_RATES.contains(audio.field("sample_rate"));
    }

    private static boolean hasStereoAacLayout(Row audio) {
        return "aac".equals(audio.field("codec_name")) && "LC".equals(audio.field("profile"))
                && "2".equals(audio.field("channels")) && "stereo".equals(audio.field("channel_layout"));
    }

    private record Clocks(BigDecimal sourceBase, BigDecimal candidateBase, BigDecimal sourceVideoOrigin,
                          BigDecimal candidateVideoOrigin, BigDecimal tolerance) { }
}
