// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.bootstrap;

import java.nio.file.Path;
import java.util.Optional;
import io.github.cernunos.slimdeo.application.AnalyzeAv1Batch;
import io.github.cernunos.slimdeo.application.BatchFiles;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch;
import io.github.cernunos.slimdeo.application.DurableAv1Batch;
import io.github.cernunos.slimdeo.application.EncodingToolsProbe;
import io.github.cernunos.slimdeo.application.PassagePreview;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;
import io.github.cernunos.slimdeo.application.VideoInspector;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegPassagePreview;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegToolsProbe;
import io.github.cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchStore;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;
import io.github.cernunos.slimdeo.infrastructure.files.LocalDesktopFiles;

record DesktopComponents(VideoInspector inspector, EncodingToolsProbe tools, BatchFiles files,
                         PlanAv1Batch planner, DurableAv1Batch batches, PassagePreview preview, AnalyzeAv1Batch analyzer) {
    static DesktopComponents create(Optional<Path> stateDirectory) {
        var tools = new FfmpegToolsProbe();
        var workspace = new LocalConversionWorkspace(stateDirectory);
        var converter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(), workspace, tools);
        var files = new LocalBatchFiles();
        var inspector = new Ffprobe();
        var store = stateDirectory.map(LocalBatchStore::new).orElseGet(LocalBatchStore::new);
        var batches = new DurableAv1Batch(new ConvertAv1Batch(converter, files), files, inspector, store,
                new LocalDesktopFiles());
        return new DesktopComponents(inspector, tools, files, new PlanAv1Batch(files), batches, new FfmpegPassagePreview(),
                new AnalyzeAv1Batch(converter, files));
    }
}
