// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.bootstrap;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import cernunos.slimdeo.application.batch.AnalyzeAv1Batch;
import cernunos.slimdeo.application.batch.OriginalFileActions;
import cernunos.slimdeo.application.batch.ConvertAv1Batch;
import cernunos.slimdeo.application.batch.DurableAv1Batch;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.EncodingToolsProbe;
import cernunos.slimdeo.application.conversion.PassagePreview;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.inspection.VideoInspector;
import cernunos.slimdeo.application.power.KeepAwake;
import cernunos.slimdeo.application.power.SleepInhibitor;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegPassagePreview;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegToolsProbe;
import cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;
import cernunos.slimdeo.infrastructure.ffprobe.FfprobeDiscovery;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.files.LocalDestinationSpace;
import cernunos.slimdeo.infrastructure.files.LocalBatchStore;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import cernunos.slimdeo.infrastructure.files.LocalDesktopFiles;
import cernunos.slimdeo.infrastructure.files.LocalOriginalArchiveFiles;
import cernunos.slimdeo.infrastructure.files.LocalOriginalTrashFiles;
import cernunos.slimdeo.infrastructure.power.LinuxSleepInhibitor;
import cernunos.slimdeo.infrastructure.power.WindowsSleepInhibitor;

record DesktopComponents(VideoInspector inspector, EncodingToolsProbe tools, BatchFiles files,
                         PlanAv1Batch planner, DurableAv1Batch batches, PassagePreview preview, AnalyzeAv1Batch analyzer,
                         OriginalFileActions originals) {
    static DesktopComponents create(Optional<Path> stateDirectory) {
        var tools = new FfmpegToolsProbe();
        var workspace = new LocalConversionWorkspace(stateDirectory);
        var converter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(), workspace, tools);
        var files = new LocalBatchFiles();
        var inspector = new Ffprobe();
        var store = stateDirectory.map(LocalBatchStore::new).orElseGet(LocalBatchStore::new);
        var batches = new DurableAv1Batch(new ConvertAv1Batch(converter, files), files, inspector, store,
                new LocalDesktopFiles());
        return new DesktopComponents(inspector, tools, files, new PlanAv1Batch(files, new FfprobeDiscovery(), store), batches,
                new FfmpegPassagePreview(), new AnalyzeAv1Batch(converter, files, new LocalDestinationSpace()),
                new OriginalFileActions(store, files, new LocalOriginalArchiveFiles(), new LocalOriginalTrashFiles()));
    }

    record DesktopPower(KeepAwake keepAwake, boolean mayDeferLock) {
    }

    static DesktopPower power() {
        String system = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (system.startsWith("windows")) {
            return new DesktopPower(new KeepAwake(new WindowsSleepInhibitor()), false);
        }
        if (system.equals("linux")) {
            return new DesktopPower(new KeepAwake(new LinuxSleepInhibitor()), true);
        }
        SleepInhibitor unsupported = reason -> Optional.empty();
        return new DesktopPower(new KeepAwake(unsupported), false);
    }
}
