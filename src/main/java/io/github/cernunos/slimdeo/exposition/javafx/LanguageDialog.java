// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.util.Locale;
import java.util.Optional;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

final class LanguageDialog {
    record Choice(Optional<Locale> language, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private LanguageDialog() {
    }

    static Optional<Choice> choose(Window owner, Messages messages, Optional<Locale> preference) {
        var choices = new ComboBox<Choice>();
        choices.setId("desktop-language-choice");
        var system = new Choice(Optional.empty(), messages.text("language.system"));
        choices.getItems().add(system);
        DesktopLanguages.available().forEach(locale ->
                choices.getItems().add(new Choice(Optional.of(locale), DesktopLanguages.label(locale))));
        choices.getSelectionModel().select(choices.getItems().stream()
                .filter(choice -> choice.language().equals(preference)).findFirst().orElse(system));
        choices.setMaxWidth(Double.MAX_VALUE);

        var prompt = new Label(messages.text("language.prompt"));
        prompt.setWrapText(true);
        prompt.setLabelFor(choices);

        var dialog = new Dialog<Choice>();
        dialog.initOwner(owner);
        dialog.setTitle(messages.text("app.title"));
        var pane = dialog.getDialogPane();
        pane.setId("desktop-language-dialog");
        pane.setContent(new VBox(10, prompt, choices));
        pane.setPrefWidth(390);
        var save = new ButtonType(messages.text("language.save"), ButtonBar.ButtonData.OK_DONE);
        var cancel = new ButtonType(messages.text("batch.keep"), ButtonBar.ButtonData.CANCEL_CLOSE);
        pane.getButtonTypes().setAll(save, cancel);
        dialog.setResultConverter(button -> save.equals(button) ? choices.getValue() : null);
        dialog.setOnShown(event -> choices.requestFocus());
        return dialog.showAndWait();
    }
}
