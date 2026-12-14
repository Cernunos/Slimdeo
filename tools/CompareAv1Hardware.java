// SPDX-License-Identifier: AGPL-3.0-only

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.application.inspection.VideoInspectionException;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.PublicationPolicy;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegToolsProbe;
import cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;

/** Local AV1 qualification on a disposable candidate, using the production verifier. */
public final class CompareAv1Hardware {
    private static final AudioMode AUDIO = AudioMode.COPY;
    private static final VideoTreatment TREATMENT = VideoTreatment.PRESERVE;
    private static final String USAGE = """
            baseline <source> <work-parent> <VMAF:95|97|99>
            candidate <absolute-ffmpeg> <amf|svt> <source> <work-parent> <QP-or-CRF> <VMAF:95|97|99>
            """;

    public static void main(String[] args) {
        try {
            execute(args);
        } catch (IllegalArgumentException failure) {
            System.err.print(USAGE);
            System.exit(2);
        } catch (TrialFailure failure) {
            System.out.println("status\t" + failure.code);
            System.exit(1);
        } catch (UnsupportedSourceException failure) {
            System.out.println("status\tSOURCE_" + failure.reason());
            System.exit(1);
        } catch (VideoInspectionException failure) {
            System.out.println("status\tINSPECTION_" + failure.reason());
            System.exit(1);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            System.out.println("status\tINTERRUPTED");
            System.exit(1);
        } catch (IOException failure) {
            System.out.println("status\tIO_FAILURE");
            System.exit(1);
        }
    }

    private static void execute(String[] args) throws IOException, InterruptedException {
        boolean baseline = args.length == 4 && "baseline".equals(args[0]);
        if (!baseline && (args.length != 7 || !"candidate".equals(args[0]))) {
            throw new IllegalArgumentException();
        }
        int sourceIndex = baseline ? 1 : 3;
        var target = QualityTarget.forPoints(Integer.parseInt(args[args.length - 1]));
        Path source = Path.of(args[sourceIndex]).toRealPath();
        Path parent = Path.of(args[sourceIndex + 1]).toRealPath();
        Path work = Files.createTempDirectory(parent, "slimdeo-av1-trial-");
        try {
            if (baseline) {
                baseline(source, work, target);
            } else {
                var encoder = Encoder.valueOf(args[2].toUpperCase(Locale.ROOT));
                candidate(Path.of(args[1]), encoder, Integer.parseInt(args[5]), source, work, target);
            }
        } finally {
            try (var files = Files.walk(work)) {
                for (Path entry : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(entry);
                }
            }
        }
    }

    private static void baseline(Path source, Path work, QualityTarget target) throws IOException, InterruptedException {
        var conversion = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(),
                new LocalConversionWorkspace(Optional.of(work.resolve("state"))), new FfmpegToolsProbe());
        long start = System.nanoTime();
        var result = conversion.convert(source, work.resolve("baseline.mkv"), target.points(), AUDIO, TREATMENT, stage -> { });
        double wall = elapsed(start);
        System.out.println("trial\tPRODUCTION_CPU_CONVERSION");
        System.out.println("setting\tCRF=" + result.crf());
        for (var cost : result.costs()) {
            seconds(cost.step().name(), cost.elapsed().toNanos() / 1e9);
        }
        seconds("CPU_CONVERSION_WALL", wall);
        report(target, result.rejectionCode().orElse("PUBLISHED"), result.sourceBytes(), result.candidateBytes(),
                result.vmafScore().map(value -> value.toPlainString()).orElse("UNAVAILABLE"));
    }

    private static void candidate(Path executable, Encoder encoder, int setting, Path source, Path work, QualityTarget target)
            throws IOException, InterruptedException {
        if (!executable.isAbsolute() || !Files.isRegularFile(executable) || !Files.isExecutable(executable)) {
            throw new TrialFailure("FFMPEG_EXECUTABLE_UNAVAILABLE");
        }
        var options = encoder.options(setting);
        requireEncoder(executable, encoder, work);
        var identity = Files.readAttributes(source, BasicFileAttributes.class);
        System.out.println("trial\tEXTERNAL_SINGLE_CANDIDATE");
        System.out.println("encoder\t" + encoder.ffmpegName);
        System.out.println("setting\t" + encoder.settingName + "=" + setting);
        long wallStart = System.nanoTime();
        long start = wallStart;
        requireSimpleSdr(new Ffprobe().inspect(source));
        var prepared = new FfmpegAv1Verifier().prepareSource(source, work, AUDIO, true, TREATMENT);
        seconds("SOURCE_INSPECTION_AND_PROOF_PREPARATION", elapsed(start));

        Path output = work.resolve("candidate.mkv");
        start = System.nanoTime();
        encode(executable, encoder, options, source, output, work);
        seconds("EXTERNAL_ENCODE_WALL", elapsed(start));

        start = System.nanoTime();
        var evidence = prepared.verify(output);
        seconds("PRODUCTION_VERIFIER_WALL", elapsed(start));
        var after = Files.readAttributes(source, BasicFileAttributes.class);
        if (!Objects.equals(identity.fileKey(), after.fileKey()) || identity.size() != after.size()
                || !identity.lastModifiedTime().equals(after.lastModifiedTime())) {
            throw new TrialFailure("SOURCE_CHANGED");
        }
        var decision = PublicationPolicy.assess(target, evidence);
        seconds("SINGLE_CANDIDATE_WALL", elapsed(wallStart));
        String checks = evidence.mediaChecks().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(item -> item.getKey() + "=" + item.getValue()).collect(Collectors.joining(","));
        System.out.println("media_checks\t" + checks);
        report(target, decision.name(), evidence.sourceBytes(), evidence.candidateBytes(),
                evidence.measurement().map(value -> value.score().toPlainString()).orElse("UNAVAILABLE"));
    }

    private static void requireSimpleSdr(VideoInfo info) throws TrialFailure {
        var details = info.details().orElseThrow(() -> new TrialFailure("SOURCE_PROFILE_OUTSIDE_TRIAL"));
        var video = details.tracks().stream().filter(track -> track.type().equals("video")).toList();
        var audio = details.tracks().stream().filter(track -> track.type().equals("audio")).toList();
        boolean compatibleAudio = audio.isEmpty() || (audio.size() == 1 && audio.getFirst().codec().equals("aac")
                && audio.getFirst().profile().equals("LC") && audio.getFirst().channels().orElse(0) == 2
                && audio.getFirst().sampleRate().orElse(0) == 48_000);
        if (!info.pixelFormat().equals("yuv420p") || !details.range().equals("tv")
                || !details.primaries().equals("bt709") || !details.transfer().equals("bt709")
                || !details.matrix().equals("bt709")
                || !details.pixelAspectRatio().equals("1:1") || !details.display().types().isEmpty()
                || details.chapterCount() != 0 || !compatibleAudio || video.size() != 1
                || details.tracks().size() != 1 + audio.size() || details.averageFrameRate().isEmpty()
                || video.getFirst().timing().nominalFrameRate().filter(rate ->
                        rate.compareTo(details.averageFrameRate().orElseThrow()) == 0).isEmpty()) {
            throw new TrialFailure("SOURCE_PROFILE_OUTSIDE_TRIAL");
        }
    }

    private static void requireEncoder(Path executable, Encoder encoder, Path work) throws IOException, InterruptedException {
        Path log = work.resolve("encoders.txt");
        run(List.of(executable.toString(), "-hide_banner", "-nostdin", "-encoders"), log, Duration.ofSeconds(15),
                "ENCODER_LIST_FAILED");
        try (var lines = Files.lines(log)) {
            boolean available = lines.map(line -> line.strip().split("\\s+", 3))
                    .anyMatch(fields -> fields.length > 1 && fields[0].startsWith("V") && fields[1].equals(encoder.ffmpegName));
            if (!available) {
                throw new TrialFailure("ENCODER_NOT_IN_BUILD");
            }
        }
    }

    private static void encode(Path executable, Encoder encoder, List<String> options, Path source, Path output, Path work)
            throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of(executable.toString(), "-hide_banner", "-nostdin", "-v", "error", "-xerror", "-n",
                "-copyts", "-start_at_zero", "-protocol_whitelist", "file", "-format_whitelist", "mov,mp4,matroska,webm",
                "-noautorotate", "-i", source.toString(), "-map", "0:V:0", "-map", "0:a:0?", "-map_metadata", "-1",
                "-map_chapters", "-1", "-fps_mode", "passthrough", "-pix_fmt", "+yuv420p", "-color_range", "tv",
                "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-c:a", "copy"));
        command.addAll(options);
        command.addAll(List.of("-f", "matroska", output.toString()));
        Path log = work.resolve("encoding.log");
        try {
            run(command, log, Duration.ofHours(6), "ENCODER_RUN_FAILED");
        } catch (TrialFailure failure) {
            if (encoder == Encoder.AMF && amfDeviceUnavailable(log)) {
                throw new TrialFailure("AMF_DEVICE_UNAVAILABLE");
            }
            throw failure;
        }
    }

    private static boolean amfDeviceUnavailable(Path log) throws IOException {
        try (var lines = Files.lines(log)) {
            return lines.anyMatch(line -> line.contains("hardware device context (AMF)")
                    || (line.contains("failed to open") && (line.contains("amfrt64") || line.contains("amfrt32"))));
        }
    }

    private static void run(List<String> command, Path log, Duration timeout, String failureCode)
            throws IOException, InterruptedException {
        var builder = new ProcessBuilder(command).directory(log.getParent().toFile()).redirectErrorStream(true)
                .redirectOutput(log.toFile());
        builder.environment().remove("FFREPORT");
        var process = builder.start();
        try {
            if (!process.waitFor(timeout.toSeconds(), TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new TrialFailure(failureCode);
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(2, TimeUnit.SECONDS);
            }
        }
    }

    private static void report(QualityTarget target, String outcome, long sourceBytes, long outputBytes, String vmaf) {
        System.out.println("target_vmaf\t" + target.points());
        System.out.println("full_vmaf\t" + vmaf);
        System.out.println("source_bytes\t" + sourceBytes);
        System.out.println("candidate_bytes\t" + outputBytes);
        System.out.println("status\t" + outcome);
    }

    private static double elapsed(long start) {
        return (System.nanoTime() - start) / 1e9;
    }

    private static void seconds(String label, double elapsed) {
        System.out.printf(Locale.ROOT, "seconds.%s\t%.3f%n", label, elapsed);
    }

    private enum Encoder {
        AMF("av1_amf", "QP", 0, 255), SVT("libsvtav1", "CRF", 1, 63);

        private final String ffmpegName;
        private final String settingName;
        private final int minimum;
        private final int maximum;

        Encoder(String ffmpegName, String settingName, int minimum, int maximum) {
            this.ffmpegName = ffmpegName;
            this.settingName = settingName;
            this.minimum = minimum;
            this.maximum = maximum;
        }

        List<String> options(int setting) {
            if (setting < minimum || setting > maximum) {
                throw new IllegalArgumentException();
            }
            String value = Integer.toString(setting);
            return switch (this) {
                case AMF -> List.of("-c:v", ffmpegName, "-quality", "balanced", "-rc", "cqp", "-qp_i", value,
                        "-qp_p", value);
                case SVT -> List.of("-c:v", ffmpegName, "-preset", "8", "-crf", value, "-svtav1-params", "lp=4");
            };
        }
    }

    private static final class TrialFailure extends IOException {
        private final String code;

        TrialFailure(String code) {
            this.code = code;
        }
    }
}
