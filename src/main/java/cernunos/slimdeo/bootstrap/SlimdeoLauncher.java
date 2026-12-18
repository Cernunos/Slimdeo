// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.bootstrap;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import cernunos.slimdeo.application.batch.DurableAv1Batch.Snapshot;
import cernunos.slimdeo.application.batch.PreparationDiagnostics;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Status;
import cernunos.slimdeo.infrastructure.files.LocalPreparationDiagnostics;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.SelectLut;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.infrastructure.ffmpeg.MediaExecutables;
import cernunos.slimdeo.infrastructure.files.DesktopReports;

/** Class-path entry point used by the native desktop launcher. */
public final class SlimdeoLauncher {
    private SlimdeoLauncher() {
    }

    public static void main(String[] args) {
        try {
            var options = DesktopOptions.parse(args);
            if (options.qualification().isPresent()) {
                qualify(options, options.qualification().orElseThrow());
            } else if (options.purgeReport().isPresent()) {
                purge(options, options.purgeReport().orElseThrow());
            } else {
                desktop(options, args);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            System.err.println("Slimdeo interrupted");
            System.exit(1);
        } catch (IOException | IllegalArgumentException failure) {
            System.err.println("Slimdeo: " + failure.getMessage());
            System.exit(1);
        }
    }

    private static void desktop(DesktopOptions options, String[] args) throws IOException {
        try (var diagnostics = new PreparationDiagnostics(new LocalPreparationDiagnostics(options.stateDirectory()))) {
            var launch = diagnostics.launch();
            try {
                Path report = options.windowReport().orElse(null);
                if (report != null) {
                    report = DesktopReports.requireNew(report, options.stateDirectory());
                }
                SlimdeoApplication.launchDesktop(args, diagnostics, launch, report);
            } catch (IOException | RuntimeException | Error failure) {
                launch.finish(Status.FAILED);
                // Return through the controlled process exit, not the native launcher's error dialog.
                throw new IOException("Desktop initialization failed", failure);
            }
        }
    }

    private static void qualify(DesktopOptions options, DesktopOptions.Conversion request)
            throws IOException, InterruptedException {
        if (request.report().equals(request.input()) || request.report().equals(request.output())
                || request.output().getParent() == null) {
            throw new IllegalArgumentException("Choose separate media and qualification report paths");
        }
        Path report = DesktopReports.requireNew(request.report(), options.stateDirectory());
        var app = DesktopComponents.create(options.stateDirectory());
        if (!app.batches().supportedTargets().contains(request.targetVmaf())) {
            throw new IllegalArgumentException("Unsupported qualification VMAF target: " + request.targetVmaf());
        }
        var treatment = request.lut().isPresent() ? SelectLut.fromFile(request.lut().orElseThrow(), app.files())
                : VideoTreatment.PRESERVE;
        var source = app.files().sourceIdentity(request.input())
                .orElseThrow(() -> new IOException("Qualification source is unavailable"));
        var entry = new BatchPlan.Entry(request.input(), Optional.of(source), Optional.of(request.output().getParent()),
                Optional.of(request.output()), Optional.empty());
        var plan = new BatchPlan(List.of(entry));
        var previous = app.batches().restore();
        var resumable = previous.filter(Snapshot::resumable).filter(snapshot -> snapshot.plan().equals(plan)
                && snapshot.videoTreatment().equals(treatment) && snapshot.audioMode() == AudioMode.AUTO
                && snapshot.targetVmaf() == request.targetVmaf());
        var tools = app.tools().inspect();
        if (resumable.isPresent()) {
            app.batches().resume(resumable.orElseThrow().id(), update -> { });
        } else {
            app.batches().start(plan, request.targetVmaf(), AudioMode.AUTO, treatment, update -> { });
        }
        var update = app.batches().restore().orElseThrow().updates().getFirst();
        var result = update.result();
        var fields = new LinkedHashMap<String, String>();
        fields.put("status", update.state().name().toLowerCase(java.util.Locale.ROOT));
        fields.put("previousBatch", previous.map(Snapshot::id).map(Object::toString).orElse(""));
        fields.put("batchResumed", Boolean.toString(resumable.isPresent()));
        treatment.lut().ifPresent(lut -> fields.put("lutSha256", lut.sha256()));
        fields.put("javaVersion", System.getProperty("java.runtime.version"));
        fields.put("javaHome", System.getProperty("java.home"));
        fields.put("ffmpegVersion", tools.ffmpegVersion().orElse(""));
        fields.put("ffprobeVersion", tools.ffprobeVersion().orElse(""));
        var executables = MediaExecutables.installed();
        fields.put("bundledMedia", Boolean.toString(MediaExecutables.usesBundledTools()));
        fields.put("ffmpegPath", executables.ffmpeg().map(Path::toString).orElse(""));
        fields.put("ffprobePath", executables.ffprobe().map(Path::toString).orElse(""));
        result.ifPresent(value -> recordResult(fields, value));
        update.error().ifPresent(error -> fields.put("detail", error.toString()));
        DesktopReports.write(report, fields);
        if (result.filter(Av1ConversionResult::published).isEmpty()) {
            throw new IOException("The packaged conversion did not publish its output. See the qualification report.");
        }
    }

    private static void recordResult(Map<String, String> report, Av1ConversionResult result) {
        report.put("vmaf", result.vmafScore().map(java.math.BigDecimal::toPlainString).orElse(""));
        report.put("sourceBytes", Long.toString(result.sourceBytes()));
        report.put("candidateBytes", Long.toString(result.candidateBytes()));
        report.put("targetVmaf", Integer.toString(result.targetVmaf()));
        result.passage().ifPresent(passage -> {
            report.put("vmafP5", passage.percentile5().toPlainString());
            report.put("weakestVmaf", passage.worstScore().toPlainString());
            report.put("weakestStart", passage.start().toString());
            report.put("weakestDuration", passage.duration().toString());
        });
        result.rejectionCode().ifPresent(code -> report.put("detail", code));
    }

    private static void purge(DesktopOptions options, Path report) throws IOException {
        Path checkedReport = DesktopReports.requireNew(report, options.stateDirectory());
        DesktopComponents.create(options.stateDirectory()).batches().purge();
        DesktopReports.write(checkedReport, Map.of("status", "purged"));
    }
}
