// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.bootstrap;

import java.util.Locale;
import javafx.application.Application;
import javafx.stage.Stage;
import io.github.cernunos.slimdeo.application.ConvertAv1;
import io.github.cernunos.slimdeo.exposition.javafx.SlimdeoView;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.FfmpegToolsProbe;
import io.github.cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;
import io.github.cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;

public final class SlimdeoApplication extends Application {
    private SlimdeoView inspectionView;

    @Override
    public void start(Stage window) {
        String language = getParameters().getNamed().get("language");
        Locale locale = language == null ? Locale.getDefault(Locale.Category.DISPLAY) : Locale.forLanguageTag(language);
        var tools = new FfmpegToolsProbe();
        var converter = new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(), new LocalConversionWorkspace(), tools);
        inspectionView = new SlimdeoView(new Ffprobe(), tools, converter, locale);
        inspectionView.show(window);
    }

    @Override
    public void stop() {
        if (inspectionView != null) {
            inspectionView.cancelOperation();
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}
