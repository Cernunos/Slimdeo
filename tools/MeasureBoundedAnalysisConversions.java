// SPDX-License-Identifier: AGPL-3.0-only

import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.EncodingAttempt;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegToolsProbe;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Replays publication, independently of the indicative analysis observations. */
class MeasureBoundedAnalysisConversions {
    private static final int TARGET = 95;
    private static final String MANIFEST = "id\tpath\taudio_mode\tduration_s\tdimensions\tfps\tvideo_frames"
            + "\tfile_bytes\tvideo_packet_bytes\tallocated_bytes\tsha256\tintegral_check";

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException("Expected a corpus directory, a new destination directory and optional replay IDs");
        }
        Path corpus = Path.of(args[0]).toRealPath();
        var ids = List.of(args).subList(2, args.length);
        var fixtures = readFixtures(corpus, Set.copyOf(ids));
        Path output = Files.createDirectory(Path.of(args[1]).toAbsolutePath());
        Path occupied = Files.writeString(output.resolve("occupied.mkv"), "Protected destination");
        String occupiedSha = sha256(occupied);
        var converter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(),
                new LocalConversionWorkspace(Optional.of(output)), new FfmpegToolsProbe());
        var tools = converter.validateTools();
        System.out.println("id\taudio_mode\toutcome\tsource_bytes\tcandidate_bytes\tcrf\tvmaf_full\tframes_full"
                + "\tmedia_checks\toutput_audio\tconversion_ms\tsource_sha256\toutput_sha256\toccupied_sha256");
        for (var fixture : fixtures) {
            verify(converter, tools, fixture, output, occupied, occupiedSha);
        }
    }

    private static List<Fixture> readFixtures(Path corpus, Set<String> ids) throws IOException {
        var lines = Files.readAllLines(corpus.resolve("inventory.tsv"));
        if (lines.isEmpty() || !lines.getFirst().equals(MANIFEST)) {
            throw new IOException("Unrecognized inventory.tsv");
        }
        var fixtures = new ArrayList<Fixture>();
        for (String line : lines.subList(1, lines.size())) {
            String[] fields = line.split("\t", -1);
            if (fields.length != 12 || !fields[0].matches("[a-z0-9-]+") || !fields[1].equals(fields[0] + ".mp4")) {
                throw new IOException("Unrecognized fixture in inventory.tsv");
            }
            if (ids.isEmpty() ? fields[11].equals("yes") : ids.contains(fields[0])) {
                fixtures.add(new Fixture(fields[0], corpus.resolve(fields[1]), AudioMode.valueOf(fields[2]),
                        Long.parseLong(fields[6]), fields[10]));
            }
        }
        if (fixtures.isEmpty() || (!ids.isEmpty() && fixtures.size() != ids.size())) {
            throw new IOException("No complete fixture selection in inventory.tsv");
        }
        return fixtures;
    }

    private static void verify(ConvertAv1 converter, EncodingToolStatus tools, Fixture fixture, Path output,
                               Path occupied, String occupiedSha) throws Exception {
        requireHash(fixture.source(), fixture.sha());
        Path destination = output.resolve(fixture.id() + ".mkv");
        long sourceBytes = Files.size(fixture.source());
        var observer = new FullAttempts();
        Av1ConversionResult result = null;
        String outcome;
        long start = System.nanoTime();
        try {
            result = converter.convertAfterToolCheck(fixture.source(), destination, TARGET, fixture.audioMode(),
                    VideoTreatment.PRESERVE, ignored -> { }, observer, tools);
            outcome = result.rejectionCode().orElse("PUBLISHED");
        } catch (IOException refusal) {
            outcome = switch (refusal) {
                case UnsupportedSourceException unsupported -> unsupported.issueCode();
                case ConversionFailure failure -> failure.issueCode();
                default -> throw refusal;
            };
        }
        double elapsed = (System.nanoTime() - start) / 1_000_000.0;
        var last = observer.last;
        if (result != null && result.published()) {
            requireFullPublication(fixture, destination, sourceBytes, result, last);
        } else if (Files.exists(destination)) {
            throw new AssertionError("A refused candidate is visible for " + fixture.id());
        }
        try {
            converter.convert(fixture.source(), occupied, TARGET, fixture.audioMode(), ignored -> { });
            throw new AssertionError("The occupied destination was not refused");
        } catch (FileAlreadyExistsException expected) {
            requireHash(occupied, occupiedSha);
        }
        requireHash(fixture.source(), fixture.sha());
        String checks = last == null ? "N/A" : last.mediaChecks().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry -> entry.getKey() + "=" + entry.getValue()).collect(Collectors.joining(","));
        String frames = last == null ? "N/A" : last.measurement().filter(proof -> proof.frameCount().isPresent())
                .map(proof -> Long.toString(proof.frameCount().orElseThrow())).orElse("N/A");
        System.out.printf(Locale.ROOT, "%s\t%s\t%s\t%d\t%s\t%s\t%s\t%s\t%s\t%s\t%.3f\t%s\t%s\t%s%n",
                fixture.id(), fixture.audioMode(), outcome, sourceBytes,
                result == null ? "N/A" : result.candidateBytes(), result == null ? "N/A" : result.crf(),
                result == null ? "N/A" : result.vmafScore().map(BigDecimal::toPlainString).orElse("N/A"), frames, checks,
                result == null ? "N/A" : result.outputAudioCodec().orElse("N/A"), elapsed,
                fixture.sha(), Files.exists(destination) ? sha256(destination) : "N/A", occupiedSha);
    }

    private static void requireFullPublication(Fixture fixture, Path output, long sourceBytes, Av1ConversionResult result,
                                               EncodingAttempt attempt) throws IOException {
        if (attempt == null || !Files.isRegularFile(output)) {
            throw new AssertionError("Missing full conversion evidence or its published file for " + fixture.id());
        }
        var measurement = attempt.measurement().orElseThrow();
        for (MediaCheck check : MediaCheck.values()) {
            if (check.requiredForProof() && attempt.mediaChecks().get(check) != CheckResult.PASSED) {
                throw new AssertionError("Missing " + check + " proof for " + fixture.id());
            }
        }
        long outputBytes = Files.size(output);
        if (measurement.coverage() != Coverage.FULL_FILE || attempt.expectedFrameCount().orElse(0) != fixture.frames()
                || measurement.frameCount().orElse(0) != fixture.frames()
                || measurement.score().compareTo(BigDecimal.valueOf(TARGET)) < 0
                || !result.vmafScore().equals(Optional.of(measurement.score()))
                || sourceBytes != result.sourceBytes() || outputBytes != result.candidateBytes() || outputBytes >= sourceBytes
                || (fixture.audioMode() == AudioMode.COPY && !result.outputAudioCodec().equals(Optional.of("aac")))) {
            throw new AssertionError("An output was published without its complete proof for " + fixture.id());
        }
    }

    private static void requireHash(Path file, String expected) throws Exception {
        if (!sha256(file).equals(expected)) {
            throw new AssertionError("A protected file changed: " + file);
        }
    }

    private static String sha256(Path file) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        try (var stream = new DigestInputStream(Files.newInputStream(file), digest)) {
            stream.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private record Fixture(String id, Path source, AudioMode audioMode, long frames, String sha) { }

    private static final class FullAttempts implements ConvertAv1.Observer {
        private EncodingAttempt last;

        @Override
        public void attempted(EncodingAttempt attempt) {
            if (attempt.scope() == Coverage.FULL_FILE) {
                last = attempt;
            }
        }
    }
}
