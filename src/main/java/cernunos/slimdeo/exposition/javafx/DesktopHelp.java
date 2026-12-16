// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import javafx.scene.Scene;
import cernunos.slimdeo.application.batch.PreparationDiagnostics.Scope;
import javafx.scene.control.Button;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;

/** Provides desktop help and shortcuts that use the same commands as the visible controls. */
final class DesktopHelp {
    private static final KeyCombination ADD_VIDEOS = new KeyCodeCombination(KeyCode.O, KeyCombination.SHORTCUT_DOWN);
    private static final KeyCombination ANALYZE_BATCH = new KeyCodeCombination(KeyCode.A,
            KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN);
    private static final KeyCombination START_OR_RESUME = new KeyCodeCombination(KeyCode.ENTER, KeyCombination.SHORTCUT_DOWN);
    private static final KeyCombination RESULTS = new KeyCodeCombination(KeyCode.F6);
    private static final KeyCombination COMPARE_PASSAGE = new KeyCodeCombination(KeyCode.P,
            KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN);
    private static final KeyCombination QUALITY_HELP = new KeyCodeCombination(KeyCode.F1);

    private final Messages messages;
    private final BatchDialogs dialogs;

    DesktopHelp(Messages messages, BatchDialogs dialogs) {
        this.messages = messages;
        this.dialogs = dialogs;
    }

    MenuButton menu(Runnable showAbout, Runnable chooseLanguage, Runnable purgeData, Path diagnosticPath) {
        var quality = new MenuItem(explain("help.quality", QUALITY_HELP));
        quality.setOnAction(event -> showQuality());
        var keyboard = new MenuItem(messages.text("help.keyboard"));
        keyboard.setOnAction(event -> dialogs.showReport("help.keyboard", keyboardHelp()));
        var about = new MenuItem(messages.text("help.about"));
        about.setOnAction(event -> showAbout.run());
        var language = new MenuItem(messages.text("language.menu"));
        language.setId("desktop-language");
        language.setOnAction(event -> chooseLanguage.run());
        var diagnostic = new MenuItem(messages.text("help.executionDiagnostic"));
        diagnostic.setId("execution-diagnostic");
        diagnostic.setOnAction(event -> dialogs.showReport("help.executionDiagnostic",
                messages.format("help.executionDiagnosticDetails", diagnosticPaths(diagnosticPath))));
        var purge = new MenuItem(messages.text("batch.data.purge"));
        purge.setId("batch-purge-all");
        purge.setOnAction(event -> purgeData.run());
        var menu = new MenuButton(messages.text("help.menu"), null, quality, keyboard, about, language, diagnostic,
                new SeparatorMenuItem(), purge);
        menu.setId("desktop-help");
        return menu;
    }

    private static String diagnosticPaths(Path conversion) {
        var paths = new java.util.ArrayList<String>();
        paths.add(conversion.toString());
        for (Scope scope : Scope.values()) {
            paths.add(conversion.resolveSibling(scope.fileName()).toString());
            paths.add(conversion.resolveSibling(scope.previousFileName()).toString());
        }
        return String.join("\n", paths);
    }

    void installShortcuts(Scene scene, Button addFiles, BooleanSupplier canEditDraft, Button analyze, Button start, Button resume,
                          BatchTable results, Button compare) {
        var shortcuts = scene.getAccelerators();
        shortcuts.put(ADD_VIDEOS, () -> {
            if (canEditDraft.getAsBoolean()) {
                addFiles.fire();
            }
        });
        shortcuts.put(START_OR_RESUME, () -> {
            if (start.isVisible() && !start.isDisabled()) {
                start.fire();
            } else if (resume.isVisible() && !resume.isDisabled()) {
                resume.fire();
            }
        });
        shortcuts.put(ANALYZE_BATCH, analyze::fire);
        shortcuts.put(RESULTS, results::focusResults);
        shortcuts.put(COMPARE_PASSAGE, compare::fire);
        shortcuts.put(QUALITY_HELP, this::showQuality);

        explainShortcut(addFiles, "batch.addFiles", ADD_VIDEOS);
        explainShortcut(analyze, "analysis.help", ANALYZE_BATCH);
        explainShortcut(start, "batch.start", START_OR_RESUME);
        explainShortcut(resume, "batch.resume", START_OR_RESUME);
        explainShortcut(compare, "passage.compareHelp", COMPARE_PASSAGE);
        results.control().setAccessibleHelp(explain("help.results", RESULTS));
    }

    private void explainShortcut(Button button, String explanation, KeyCombination key) {
        String help = explain(explanation, key);
        button.setTooltip(new Tooltip(help));
        button.setAccessibleHelp(help);
    }

    private String explain(String action, KeyCombination key) {
        return messages.format("help.itemShortcut", messages.text(action), key.getDisplayText());
    }

    private void showQuality() {
        dialogs.showReport("help.quality", messages.qualityHelp());
    }

    private String keyboardHelp() {
        return String.join("\n",
                explain("batch.addFiles", ADD_VIDEOS),
                explain("analysis.run", ANALYZE_BATCH),
                explain("help.run", START_OR_RESUME),
                explain("help.results", RESULTS),
                explain("passage.compare", COMPARE_PASSAGE),
                explain("help.quality", QUALITY_HELP),
                "", messages.text("help.keyboardTraversal"));
    }
}
