// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.bootstrap;

import java.util.Locale;
import javafx.application.Application;
import javafx.stage.Stage;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.application.ConvertAv1Batch;
import io.github.cernunos.slimdeo.application.DurableAv1Batch;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;
import io.github.cernunos.slimdeo.exposition.javafx.SlimdeoView;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegPassagePreview;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegToolsProbe;
import io.github.cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchStore;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;

public final class SlimdeoApplication extends Application {
    private SlimdeoView view;

    @Override
    public void start(Stage window) {
        String language = getParameters().getNamed().get("language");
        Locale locale = language == null ? Locale.getDefault(Locale.Category.DISPLAY) : Locale.forLanguageTag(language);
        var tools = new FfmpegToolsProbe();
        var converter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(), new LocalConversionWorkspace(), tools);
        var files = new LocalBatchFiles();
        var inspector = new Ffprobe();
        var batch = new DurableAv1Batch(new ConvertAv1Batch(converter, files), files, inspector, new LocalBatchStore());
        view = new SlimdeoView(inspector, tools, new PlanAv1Batch(files), batch, new FfmpegPassagePreview(), locale);
        view.show(window);
    }

    @Override
    public void stop() {
        if (view != null) {
            view.cancelOperation();
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}
