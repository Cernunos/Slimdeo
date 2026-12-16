// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.bootstrap;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.image.Image;
import javafx.stage.Stage;
import cernunos.slimdeo.application.batch.PreparationDiagnostics;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Status;
import cernunos.slimdeo.exposition.javafx.DesktopLanguages;
import cernunos.slimdeo.exposition.javafx.SlimdeoView;
import cernunos.slimdeo.infrastructure.ffmpeg.MediaExecutables;
import cernunos.slimdeo.infrastructure.files.DesktopReports;
import cernunos.slimdeo.infrastructure.files.LocalFolderCollections;
import cernunos.slimdeo.infrastructure.files.LocalLanguagePreferences;
import cernunos.slimdeo.infrastructure.files.LocalSleepPreference;

public final class SlimdeoApplication extends Application {
    private SlimdeoView view;
    private static PreparationDiagnostics diagnostics;
    private static PreparationDiagnostics.Capture launchReceipt;

    @Override
    public void start(Stage window) throws IOException {
        var named = getParameters().getNamed();
        var options = DesktopOptions.from(named);
        Path report = options.windowReport().orElse(null);
        if (report != null) {
            report = DesktopReports.requireNew(report, options.stateDirectory());
        }
        var app = DesktopComponents.create(options.stateDirectory());
        var power = DesktopComponents.power();
        var languagePreferences = new LocalLanguagePreferences(options.stateDirectory());
        var collections = new LocalFolderCollections(options.stateDirectory());
        var sleepPreference = new LocalSleepPreference(options.stateDirectory());
        Optional<Locale> configured = readLanguage(languagePreferences);
        Locale locale = named.containsKey("language") ? options.locale() : configured.orElse(options.locale());
        view = new SlimdeoView(app.inspector(), app.tools(), app.planner(), app.batches(), app.preview(), app.analyzer(),
                locale, MediaExecutables.usesBundledTools(), app.files(), languagePreferences, configured,
                power.keepAwake(), sleepPreference, readKeepAwake(sleepPreference), power.mayDeferLock(), collections, app.originals(), diagnostics);
        window.getIcons().setAll(windowIcon(16), windowIcon(32), windowIcon(256));
        view.show(window);
        launchReceipt.finish(Status.COMPLETE);
        if (report != null) {
            checkWindow(window, report, DesktopLanguages.resolved(locale));
        }
    }

    private static Optional<Locale> readLanguage(LocalLanguagePreferences preferences) {
        try {
            return preferences.read();
        } catch (IOException | SecurityException inaccessible) {
            return Optional.empty();
        }
    }

    private static boolean readKeepAwake(LocalSleepPreference preference) {
        try {
            return preference.enabled();
        } catch (IOException | SecurityException inaccessible) {
            return false;
        }
    }

    private static Image windowIcon(int size) {
        return new Image(SlimdeoApplication.class.getResource("/branding/slimdeo-" + size + ".png").toExternalForm());
    }

    private static void checkWindow(Stage window, Path report, Locale language) {
        var delay = new PauseTransition(javafx.util.Duration.millis(350));
        delay.setOnFinished(event -> {
            try {
                if (!window.isShowing() || window.getScene().getRoot().getLayoutBounds().getWidth() <= 0) {
                    throw new IOException("The installed application did not open a laid-out window");
                }
                if (window.getIcons().isEmpty() || window.getIcons().stream().anyMatch(Image::isError)) {
                    throw new IOException("The installed application did not load its window icons");
                }
                DesktopReports.write(report, Map.of("status", "ready", "language", language.getLanguage(),
                        "languageTag", language.toLanguageTag(),
                        "version", System.getProperty("slimdeo.version", ""),
                        "revision", System.getProperty("slimdeo.source.revision", ""),
                        "javaVersion", System.getProperty("java.runtime.version"), "javaHome", System.getProperty("java.home")));
                Platform.exit();
            } catch (IOException failure) {
                System.err.println("Slimdeo: " + failure.getMessage());
                System.exit(1);
            }
        });
        delay.play();
    }

    @Override
    public void stop() {
        if (view != null) {
            view.cancelOperation();
        }
    }

    static void launchDesktop(String[] args, PreparationDiagnostics receipts, PreparationDiagnostics.Capture launch) {
        diagnostics = receipts;
        launchReceipt = launch;
        Application.launch(SlimdeoApplication.class, args);
    }

    public static void main(String[] args) {
        SlimdeoLauncher.main(args);
    }
}
